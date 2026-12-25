use crate::{
    crypto,
    store::{Actor, Command, Fault, Store},
};
use axum::{
    body::Body,
    extract::{ConnectInfo, DefaultBodyLimit, Path, State},
    http::{
        header::{HOST, ORIGIN},
        uri::Authority,
        HeaderMap, HeaderValue, Request, StatusCode,
    },
    middleware::{self, Next},
    response::{Html, IntoResponse, Response},
    routing::{get, post},
    Json, Router,
};
use serde::Deserialize;
use serde_json::{json, Value};
use std::{
    net::SocketAddr,
    sync::{Arc, Mutex},
};
use tokio::sync::Semaphore;

#[derive(Clone)]
pub struct App {
    pub downloads: Option<Arc<crate::downloads::Downloads>>,
    pub downloads_error: Option<String>,
    pub store: Arc<Mutex<Store>>,
    pub origin: String,
    pub dev: bool,
    pub device: bool,
    pub gate: Arc<Semaphore>,
    pub requests: Arc<Semaphore>,
    pub admin_allow: Vec<ipnet::IpNet>,
    pub bind_devices: bool,
}
impl IntoResponse for Fault {
    fn into_response(self) -> Response {
        (
            StatusCode::from_u16(self.0).unwrap_or(StatusCode::INTERNAL_SERVER_ERROR),
            Json(json!({"error":self.1})),
        )
            .into_response()
    }
}
async fn blocking<T: Send + 'static>(
    app: App,
    f: impl FnOnce(&mut Store) -> crate::store::Result<T> + Send + 'static,
) -> crate::store::Result<T> {
    let permit = app
        .gate
        .clone()
        .try_acquire_owned()
        .map_err(|_| Fault(503, "Server is busy; retry shortly".into()))?;
    tokio::task::spawn_blocking(move || {
        let _permit = permit;
        let mut store = app
            .store
            .lock()
            .map_err(|_| Fault(500, "Storage unavailable".into()))?;
        f(&mut store)
    })
    .await
    .map_err(|_| Fault(500, "Worker failed".into()))?
}
fn credential(h: &HeaderMap, device: bool) -> crate::store::Result<String> {
    if let Some(b) = h
        .get("authorization")
        .and_then(|x| x.to_str().ok())
        .and_then(|s| s.strip_prefix("Bearer "))
    {
        return Ok(b.into());
    }
    if !device {
        // HTTP/2 permits Cookie fields to be split for compression. Reading
        // only the first field drops our session when another site's cookie
        // comes first (cookies on the same host are shared across ports).
        let mut session: Option<&str> = None;
        for value in h.get_all("cookie") {
            if let Ok(value) = value.to_str() {
                for part in value.split(';') {
                    if let Some(token) = part.trim().strip_prefix("field_session=") {
                        if session.is_some_and(|previous| previous != token) {
                            return Err(Fault(401, "Conflicting browser session cookies; clear the Field Notes session cookie and sign in again".into()));
                        }
                        session = Some(token);
                    }
                }
            }
        }
        if let Some(token) = session {
            return Ok(token.into());
        }
    }
    Err(Fault(401, "Sign in required".into()))
}
fn csrf(token: &str) -> String {
    crypto::digest(format!("csrf:{token}").as_bytes())
}
// Canonicalize an HTTP request authority (Host or HTTP/2 :authority) for
// same-origin comparison. Reject userinfo, malformed ports and hostnames.
fn normalized_authority(raw: &str, scheme: &str) -> Option<(String, u16)> {
    if raw.contains('@') {
        return None;
    }
    let authority: Authority = raw.parse().ok()?;
    let host = authority.host();
    let hostname = if let Some(ipv6) = host.strip_prefix('[') {
        let address: std::net::Ipv6Addr = ipv6.strip_suffix(']')?.parse().ok()?;
        format!("[{address}]")
    } else {
        // Browsers serialize DNS names in ASCII (IDNA where needed). Preserve
        // a trailing DNS root dot rather than equating distinct browser origins.
        let name = host.strip_suffix('.').unwrap_or(host);
        if name.is_empty()
            || !name.split('.').all(|label| {
                let bytes = label.as_bytes();
                !bytes.is_empty()
                    && bytes.len() <= 63
                    && bytes[0].is_ascii_alphanumeric()
                    && bytes[bytes.len() - 1].is_ascii_alphanumeric()
                    && bytes
                        .iter()
                        .all(|b| b.is_ascii_alphanumeric() || *b == b'-' || *b == b'_')
            })
        {
            return None;
        }
        host.to_ascii_lowercase()
    };
    // Checking the entire suffix also rejects invalid/empty ports that
    // Authority::port_u16() would otherwise silently treat as absent.
    let port = match authority.as_str().strip_prefix(host)? {
        "" => {
            if scheme == "http" {
                80
            } else {
                443
            }
        }
        explicit => explicit
            .strip_prefix(':')?
            .parse::<u16>()
            .ok()
            .filter(|p| *p != 0)?,
    };
    Some((hostname, port))
}

// The configured app.origin is the phone enrollment URL, not the set of
// browser hostnames. Check the browser Origin against the actual target of
// this direct HTTP request; forwarded host/proto headers are never trusted.
fn origin_allowed(request: &Request<Body>, dev: bool) -> bool {
    let all_origins = request.headers().get_all(ORIGIN);
    let mut origins = all_origins.iter();
    let Some(origin) = origins.next() else {
        return true; // Preserve existing behavior for requests without Origin.
    };
    if origins.next().is_some() {
        return false;
    }
    let Some(origin) = origin.to_str().ok() else {
        return false;
    };
    let scheme = if dev { "http" } else { "https" };
    let Some((origin_scheme, origin_authority)) = origin.split_once("://") else {
        return false;
    };
    if !origin_scheme.eq_ignore_ascii_case(scheme) {
        return false;
    }
    let Some(expected) = normalized_authority(origin_authority, scheme) else {
        return false;
    };
    // A supplied HTTP/2 :scheme or absolute-form URI cannot claim HTTP on
    // the TLS listener (or HTTPS on the loopback-only development listener).
    if request
        .uri()
        .scheme_str()
        .is_some_and(|value| !value.eq_ignore_ascii_case(scheme))
    {
        return false;
    }
    let uri_authority = request
        .uri()
        .authority()
        .map(|value| normalized_authority(value.as_str(), scheme));
    let all_hosts = request.headers().get_all(HOST);
    let mut hosts = all_hosts.iter();
    let host_authority = hosts.next().map(|value| {
        value
            .to_str()
            .ok()
            .and_then(|host| normalized_authority(host, scheme))
    });
    if hosts.next().is_some() {
        return false;
    }
    // Both fields may be supplied. Fail closed when they disagree rather
    // than selecting whichever one happens to match Origin.
    let target = match (uri_authority, host_authority) {
        (Some(Some(uri)), Some(Some(host))) if uri == host => Some(uri),
        (Some(Some(uri)), None) => Some(uri),
        (None, Some(Some(host))) => Some(host),
        _ => None,
    };
    target.is_some_and(|authority| authority == expected)
}

async fn secure(State(app): State<App>, request: Request<Body>, next: Next) -> Response {
    let path = request.uri().path();
    let bootstrap = matches!(
        path,
        "/api/enrollment/claim" | "/api/enrollment/status" | "/api/enrollment/cancel"
    );
    if bootstrap
        && (request.headers().contains_key("cookie")
            || request.headers().contains_key("origin")
            || request.headers().contains_key("authorization"))
    {
        return Fault(
            403,
            "Enrollment must be initiated by the phone through its pinned connection".into(),
        )
        .into_response();
    }
    if app.device
        && app.bind_devices
        && !bootstrap
        && !matches!(path, "/health" | "/api/login" | "/api/device/activate")
    {
        let peer = match request.extensions().get::<ConnectInfo<SocketAddr>>() {
            Some(c) => c.0.ip(),
            None => return Fault(403, "Direct device connection required".into()).into_response(),
        };
        let token = match credential(request.headers(), true) {
            Ok(t) => t,
            Err(e) => return e.into_response(),
        };
        if let Err(e) = blocking(app.clone(), move |s| s.authorize_device(&token, peer)).await {
            return e.into_response();
        }
    }
    if !app.device && !app.dev {
        let remote = request
            .extensions()
            .get::<ConnectInfo<SocketAddr>>()
            .map(|c| c.0.ip());
        if !remote.is_some_and(|ip| app.admin_allow.iter().any(|network| network.contains(&ip))) {
            return Fault(
                403,
                "Management access is restricted to the configured LAN".into(),
            )
            .into_response();
        }
    }
    if !app.device && path.starts_with("/api/") && path != "/api/login" && !bootstrap {
        if let Ok(token) = credential(request.headers(), false) {
            let cookie_only = !request.headers().contains_key("authorization");
            let active = request
                .headers()
                .get("x-field-activity")
                .is_some_and(|v| v == "1");
            if let Err(error) = blocking(app.clone(), move |s| {
                s.authorize_browser(&token)?;
                if cookie_only {
                    s.browser_activity(&token, active)?;
                }
                Ok(())
            })
            .await
            {
                return error.into_response();
            }
        }
    }
    let _request_slot = match app.requests.clone().try_acquire_owned() {
        Ok(p) => p,
        Err(_) => return Fault(503, "Too many requests; retry shortly".into()).into_response(),
    };
    if request
        .headers()
        .get("x-field-protocol")
        .is_some_and(|h| h.as_bytes() != b"1")
    {
        return Fault(
            426,
            "Unsupported protocol; update the client before synchronizing".into(),
        )
        .into_response();
    }
    if !origin_allowed(&request, app.dev) {
        return Fault(403, "Origin not permitted".into()).into_response();
    }
    let mutation = !matches!(
        *request.method(),
        axum::http::Method::GET | axum::http::Method::HEAD
    );
    let login = request.uri().path() == "/api/login"
        || bootstrap
        || (app.device && request.uri().path() == "/api/device/activate");
    if mutation && !login {
        let native = request.headers().contains_key("authorization");
        if !native {
            let token = match credential(request.headers(), app.device) {
                Ok(t) => t,
                Err(e) => return e.into_response(),
            };
            if request
                .headers()
                .get("x-field-csrf")
                .and_then(|h| h.to_str().ok())
                != Some(csrf(&token).as_str())
            {
                return Fault(403, "Request verification failed".into()).into_response();
            }
        }
    }
    let mut response =
        match tokio::time::timeout(std::time::Duration::from_secs(30), next.run(request)).await {
            Ok(r) => r,
            Err(_) => {
                Fault(504, "Request timed out; retry the same operation ID".into()).into_response()
            }
        };
    let headers = response.headers_mut();
    for (k,v) in [("x-dns-prefetch-control","off"),("cache-control","no-store"),("x-content-type-options","nosniff"),("referrer-policy","no-referrer"),("x-frame-options","DENY"),("permissions-policy","camera=(), microphone=(), geolocation=()"),("content-security-policy","default-src 'none'; script-src 'self'; style-src 'self'; img-src 'self' blob: data:; connect-src 'self'; font-src 'self'; media-src 'self'; base-uri 'none'; form-action 'self'; frame-ancestors 'none'")] {headers.insert(k,HeaderValue::from_static(v));}
    response
}
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct Login {
    name: String,
    password: String,
    device: String,
}
async fn login(
    State(app): State<App>,
    ConnectInfo(addr): ConnectInfo<SocketAddr>,
    Json(input): Json<Login>,
) -> Result<Response, Fault> {
    let source = addr.ip().to_string();
    let device = app.device;
    let bound = device && app.bind_devices;
    let dev = app.dev;
    let (token, actor) = blocking(app.clone(), move |s| {
        if bound {
            s.login_enrolled(&input.name, &input.password, &input.device, addr.ip())
        } else {
            s.login(&input.name, &input.password, &input.device, &source)
        }
    })
    .await?;
    if !device {
        let saved = token.clone();
        blocking(app.clone(), move |s| s.begin_browser(&saved)).await?;
    }
    let mut response = Json(if device {
        json!({"actor":actor,"token":token})
    } else {
        json!({"actor":actor,"csrf":csrf(&token)})
    })
    .into_response();
    if !device {
        response.headers_mut().insert(
            "set-cookie",
            HeaderValue::from_str(&format!(
                "field_session={token}; HttpOnly; Path=/; SameSite=Strict{}",
                if dev { "" } else { "; Secure" }
            ))
            .map_err(|_| Fault(500, "Session failed".into()))?,
        );
    }
    Ok(response)
}
async fn session(State(app): State<App>, h: HeaderMap) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(
        blocking(app, move |s| {
            Ok(json!({"actor":s.actor(&token)?,"csrf":csrf(&token)}))
        })
        .await?,
    ))
}
async fn logout(State(app): State<App>, h: HeaderMap) -> Result<Response, Fault> {
    let token = credential(&h, app.device)?;
    blocking(app, move |s| {
        let a = s.actor(&token)?;
        s.db.execute("DELETE FROM sessions WHERE id=?", [a.session_id])?;
        Ok(())
    })
    .await?;
    let mut r = Json(json!({"ok":true})).into_response();
    r.headers_mut().insert(
        "set-cookie",
        HeaderValue::from_static(
            "field_session=; HttpOnly; Secure; Path=/; SameSite=Strict; Max-Age=0",
        ),
    );
    Ok(r)
}
async fn reauth(
    State(app): State<App>,
    h: HeaderMap,
    Json(b): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    let password = b["password"].as_str().unwrap_or("").to_owned();
    blocking(app, move |s| {
        let a = s.actor(&token)?;
        s.reauthenticate(&a, &password)
    })
    .await?;
    Ok(Json(json!({"ok":true})))
}
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct PasswordChange {
    current_password: String,
    new_password: String,
    #[serde(default)]
    sign_out_devices: bool,
}
async fn change_password(
    State(app): State<App>,
    h: HeaderMap,
    Json(input): Json<PasswordChange>,
) -> Result<Response, Fault> {
    let token = credential(&h, false)?;
    let dev = app.dev;
    let result = blocking(app, move |s| {
        let current = zeroize::Zeroizing::new(input.current_password);
        let next = zeroize::Zeroizing::new(input.new_password);
        s.change_password(&token, &current, &next, input.sign_out_devices)
    })
    .await?;
    let mut response = Json(result).into_response();
    response.headers_mut().insert(
        "set-cookie",
        HeaderValue::from_static(if dev {
            "field_session=; HttpOnly; Path=/; SameSite=Strict; Max-Age=0"
        } else {
            "field_session=; HttpOnly; Secure; Path=/; SameSite=Strict; Max-Age=0"
        }),
    );
    Ok(response)
}
async fn snapshot(
    State(app): State<App>,
    h: HeaderMap,
) -> Result<Json<crate::store::Snapshot>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(
        blocking(app, move |s| {
            let actor = s.actor(&token)?;
            s.snapshot(actor)
        })
        .await?,
    ))
}
async fn people(State(app): State<App>, h: HeaderMap) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(blocking(app, move |s| s.people(&token)).await?))
}
async fn head(State(app): State<App>, h: HeaderMap) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(
        blocking(app, move |s| {
            s.actor(&token)?;
            let (e, g, q) = s.meta()?;
            Ok(json!({"epoch":e,"generation":g,"sequence":q,"directory_revision":s.directory_revision()?,"history_revision":s.recovery_revision()?,"compatibility":crate::store::Store::compatibility(),"server_time_ms":std::time::SystemTime::now().duration_since(std::time::UNIX_EPOCH).unwrap_or_default().as_millis() as u64,"clock_health":s.clock_health()}))
        })
        .await?,
    ))
}
async fn command(
    State(app): State<App>,
    h: HeaderMap,
    Json(c): Json<Command>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(
        blocking(app, move |s| {
            let actor = s.actor(&token)?;
            let mut result = s.command(&token, c)?;
            if let Some(value) = result.get_mut("record") {
                let record: crate::store::Record = serde_json::from_value(value.clone())
                    .map_err(|_| Fault(500, "Invalid command record".into()))?;
                *value = serde_json::to_value(crate::store::Store::notification_projection(
                    record, &actor,
                ))
                .map_err(|_| Fault(500, "Invalid command record".into()))?;
            }
            Ok(result)
        })
        .await?,
    ))
}
async fn history(
    State(app): State<App>,
    h: HeaderMap,
    Json(body): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(blocking(app, move |s| s.history(&token, body)).await?))
}
async fn recovery(
    State(app): State<App>,
    h: HeaderMap,
    Json(body): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(
        blocking(app, move |s| s.content_recovery(&token, body)).await?,
    ))
}
async fn image(
    State(app): State<App>,
    h: HeaderMap,
    Path(oid): Path<String>,
) -> Result<Response, Fault> {
    let token = credential(&h, app.device)?;
    let bytes = blocking(app, move |s| {
        s.actor(&token)?;
        s.image(&oid)
    })
    .await?;
    Ok((
        [
            ("content-type", "image/png"),
            ("content-disposition", "inline; filename=attachment.png"),
        ],
        bytes,
    )
        .into_response())
}
async fn admin_get(State(app): State<App>, h: HeaderMap) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(
        blocking(app, move |s| s.admin_snapshot(&s.actor(&token)?)).await?,
    ))
}
async fn admin_post(
    State(app): State<App>,
    h: HeaderMap,
    Json(b): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(blocking(app, move |s| s.admin(&token, b)).await?))
}
async fn backup(State(app): State<App>, h: HeaderMap) -> Result<Response, Fault> {
    let token = credential(&h, app.device)?;
    let data = blocking(app, move |s| {
        let a: Actor = s.actor(&token)?;
        if a.role != "owner" || !a.elevated {
            return Err(Fault(
                403,
                "Owner and recent reauthentication required".into(),
            ));
        }
        s.budget(&format!("backup:{}", a.user_id), 3)?;
        s.export_backup()
    })
    .await?;
    let size = data.size;
    let file = tokio::fs::File::open(&data.path)
        .await
        .map_err(|_| Fault(500, "Open encrypted backup download".into()))?;
    let stream = futures_util::stream::try_unfold((file, data), |(mut file, guard)| async move {
        use tokio::io::AsyncReadExt;
        let mut bytes = vec![0u8; 64 * 1024];
        let count = file.read(&mut bytes).await?;
        if count == 0 {
            Ok::<_, std::io::Error>(None)
        } else {
            bytes.truncate(count);
            Ok(Some((bytes, (file, guard))))
        }
    });
    let mut response = (
        [
            ("content-type", "application/octet-stream"),
            (
                "content-disposition",
                "attachment; filename=field-notes.backup",
            ),
        ],
        Body::from_stream(stream),
    )
        .into_response();
    response.headers_mut().insert(
        "content-length",
        HeaderValue::from_str(&size.to_string())
            .map_err(|_| Fault(500, "Invalid backup size".into()))?,
    );
    Ok(response)
}
async fn invite(
    State(app): State<App>,
    h: HeaderMap,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, false)?;
    let user = input
        .get("user_id")
        .and_then(Value::as_str)
        .ok_or(Fault(400, "Choose a household user".into()))?
        .to_owned();
    if input.as_object().is_none_or(|v| v.len() != 1) {
        return Err(Fault(400, "Unexpected invitation fields".into()));
    }
    Ok(Json(
        blocking(app, move |s| s.enrollment_invite(&token, &user)).await?,
    ))
}
async fn tunnel_invite(
    State(app): State<App>,
    h: HeaderMap,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, false)?;
    Ok(Json(
        blocking(app, move |s| s.tunnel_invitation(&token, input)).await?,
    ))
}
async fn devices(State(app): State<App>, h: HeaderMap) -> Result<Json<Value>, Fault> {
    let token = credential(&h, false)?;
    Ok(Json(
        blocking(app, move |s| s.enrollment_overview(&token)).await?,
    ))
}
async fn android_download_info(State(app): State<App>) -> Json<Value> {
    Json(app.downloads.as_ref().map_or(
        json!({"available":false,"error":app.downloads_error}),
        |d| d.metadata(),
    ))
}
#[derive(Deserialize)]
#[serde(deny_unknown_fields)]
struct UpdateClient {
    installed_signer_sha256: String,
}
async fn device_update_info(State(app): State<App>, h: HeaderMap) -> Result<Json<Value>, Fault> {
    device_update_metadata(app, h, None).await
}
async fn device_update_offer(
    State(app): State<App>,
    h: HeaderMap,
    Json(client): Json<UpdateClient>,
) -> Result<Json<Value>, Fault> {
    if client.installed_signer_sha256.len() != 64
        || !client
            .installed_signer_sha256
            .bytes()
            .all(|c| c.is_ascii_digit() || (b'a'..=b'f').contains(&c))
    {
        return Err(Fault(400, "Invalid installed APK certificate".into()));
    }
    device_update_metadata(app, h, Some(client.installed_signer_sha256)).await
}
async fn device_update_metadata(
    app: App,
    h: HeaderMap,
    signer: Option<String>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, true)?;
    blocking(app.clone(), move |s| s.actor(&token).map(|_| ())).await?;
    let mut info = app.downloads.as_ref().map_or(
        json!({"available":false,"error":app.downloads_error}),
        |d| d.update_for_signer(signer.as_deref()),
    );
    info["compatibility"] = crate::store::Store::compatibility();
    Ok(Json(info))
}
async fn device_update_chunk(
    State(app): State<App>,
    h: HeaderMap,
    Path((digest, index)): Path<(String, u64)>,
) -> Result<Response, Fault> {
    let token = credential(&h, true)?;
    blocking(app.clone(), move |s| s.actor(&token).map(|_| ())).await?;
    app.downloads
        .as_ref()
        .ok_or(Fault(404, "Update unavailable".into()))?
        .chunk(&digest, index)
        .await
}
async fn android_apk(State(app): State<App>) -> Result<Response, Fault> {
    app.downloads
        .as_ref()
        .ok_or(Fault(404, "Android download unavailable".into()))?
        .file("field-notes.apk")
        .await
}
async fn android_legacy(
    State(app): State<App>,
    Path(name): Path<String>,
) -> Result<Response, Fault> {
    app.downloads
        .as_ref()
        .ok_or(Fault(404, "Android download unavailable".into()))?
        .legacy_file(&name)
        .await
}
async fn android_checksum(State(app): State<App>) -> Result<Response, Fault> {
    app.downloads
        .as_ref()
        .ok_or(Fault(404, "Android download unavailable".into()))?
        .file("field-notes.apk.sha256")
        .await
}
async fn android_signer(State(app): State<App>) -> Result<Response, Fault> {
    app.downloads
        .as_ref()
        .ok_or(Fault(404, "Android download unavailable".into()))?
        .file("field-notes.apk.signer.txt")
        .await
}
async fn transfer_export(State(app): State<App>, h: HeaderMap) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(
        blocking(app, move |s| s.transfer_export(&token)).await?,
    ))
}
async fn transfer_recovered(State(app): State<App>, h: HeaderMap) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(
        blocking(app, move |s| s.transfer_recovered(&token)).await?,
    ))
}
async fn transfer_media(
    State(app): State<App>,
    h: HeaderMap,
    Path(id): Path<String>,
) -> Result<Response, Fault> {
    let token = credential(&h, app.device)?;
    let bytes = blocking(app, move |s| s.transfer_recovered_media(&token, &id)).await?;
    Ok(([("content-type", "application/octet-stream")], bytes).into_response())
}
async fn transfer_post(
    State(app): State<App>,
    h: HeaderMap,
    Path(action): Path<String>,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, app.device)?;
    Ok(Json(
        blocking(app, move |s| match action.as_str() {
            "prepare" => s.transfer_prepare(&token, &input),
            "review" => s.transfer_review(&token, &input),
            "image" => s.transfer_image(&token, &input),
            "commit" => s.transfer_commit(&token, &input),
            "cancel" => s.transfer_cancel(&token, &input),
            "restore" => s.transfer_restore(&token, &input),
            "discard" => s.transfer_discard(&token, &input),
            _ => Err(Fault(404, "Transfer action not found".into())),
        })
        .await?,
    ))
}
async fn transfer_guard(State(app): State<App>, request: Request<Body>, next: Next) -> Response {
    use futures_util::StreamExt;
    static GATE: std::sync::OnceLock<Arc<Semaphore>> = std::sync::OnceLock::new();
    let permit = match GATE
        .get_or_init(|| Arc::new(Semaphore::new(1)))
        .clone()
        .try_acquire_owned()
    {
        Ok(p) => p,
        Err(_) => {
            return Fault(
                429,
                "Another archive transfer is active; retry shortly".into(),
            )
            .into_response()
        }
    };
    let token = match credential(request.headers(), app.device) {
        Ok(t) => t,
        Err(e) => return e.into_response(),
    };
    if let Err(error) = blocking(app, move |s| s.actor(&token).map(|_| ())).await {
        return error.into_response();
    }
    let (parts, body) = next.run(request).await.into_parts();
    let stream = futures_util::stream::try_unfold(
        (body.into_data_stream(), permit),
        |(mut body, permit)| async move {
            match body.next().await {
                Some(Ok(bytes)) => Ok(Some((bytes, (body, permit)))),
                Some(Err(error)) => Err(error),
                None => Ok(None),
            }
        },
    );
    Response::from_parts(parts, Body::from_stream(stream))
}
async fn approve(
    State(app): State<App>,
    h: HeaderMap,
    Path(id): Path<String>,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, false)?;
    let code = input
        .get("verification")
        .and_then(Value::as_str)
        .filter(|c| c.len() <= 12)
        .ok_or(Fault(400, "Enter the phone verification code".into()))?
        .to_owned();
    if input.as_object().is_none_or(|v| v.len() != 1) {
        return Err(Fault(400, "Unexpected approval fields".into()));
    }
    Ok(Json(
        blocking(app, move |s| s.enrollment_approve(&token, &id, &code)).await?,
    ))
}
async fn revoke_device(
    State(app): State<App>,
    h: HeaderMap,
    Path(id): Path<String>,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, false)?;
    Ok(Json(
        blocking(app, move |s| s.enrollment_revoke(&token, &id, input)).await?,
    ))
}
async fn claim(
    State(app): State<App>,
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let private = app.device;
    Ok(Json(
        blocking(app, move |s| {
            s.authorize_enrollment_source(&input, peer.ip(), private)?;
            s.enrollment_claim(input, &peer.ip().to_string())
        })
        .await?,
    ))
}
async fn purge_device(
    State(app): State<App>,
    h: HeaderMap,
    Path(id): Path<String>,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let token = credential(&h, false)?;
    Ok(Json(
        blocking(app, move |s| s.enrollment_purge(&token, &id, input)).await?,
    ))
}
async fn enrollment_status(
    State(app): State<App>,
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let private = app.device;
    Ok(Json(
        blocking(app, move |s| {
            s.authorize_enrollment_source(&input, peer.ip(), private)?;
            s.budget(&format!("enroll-status:{}", peer.ip()), 300)?;
            s.enrollment_status(input)
        })
        .await?,
    ))
}
async fn cancel_enrollment(
    State(app): State<App>,
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Fault> {
    let private = app.device;
    Ok(Json(
        blocking(app, move |s| {
            s.authorize_enrollment_source(&input, peer.ip(), private)?;
            s.budget(&format!("enroll-cancel:{}", peer.ip()), 30)?;
            s.enrollment_cancel(input)
        })
        .await?,
    ))
}
async fn revoke_self(
    State(app): State<App>,
    h: HeaderMap,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Fault> {
    if input.as_object().is_none_or(|v| !v.is_empty()) {
        return Err(Fault(400, "Unexpected removal fields".into()));
    }
    let token = credential(&h, true)?;
    Ok(Json(blocking(app, move |s| s.revoke_self(&token)).await?))
}
async fn activate(
    State(app): State<App>,
    ConnectInfo(peer): ConnectInfo<SocketAddr>,
    Json(input): Json<Value>,
) -> Result<Json<Value>, Fault> {
    Ok(Json(
        blocking(app, move |s| {
            s.budget(&format!("activate:{}", peer.ip()), 60)?;
            s.activate_device(input, peer.ip())
        })
        .await?,
    ))
}
pub fn router(app: App) -> Router {
    let mut routes = Router::new()
        .route(
            "/health",
            get(|| async { Json(json!({"ok":true,"version":env!("CARGO_PKG_VERSION")})) }),
        )
        .route("/api/login", post(login))
        .route("/api/session", get(session))
        .route("/api/logout", post(logout))
        .route("/api/reauth", post(reauth))
        .route("/api/snapshot", get(snapshot))
        .route("/api/people", get(people))
        .route("/api/head", get(head))
        .route("/api/history", post(history))
        .route(
            "/api/recovery",
            post(recovery).layer(DefaultBodyLimit::max(16 * 1024)),
        )
        .route("/api/commands", post(command))
        .route("/api/images/{id}", get(image));
    routes = routes.merge(
        Router::new()
            .route("/api/transfer/export", get(transfer_export))
            .route("/api/transfer/recovered", get(transfer_recovered))
            .route("/api/transfer/media/{id}", get(transfer_media))
            .route("/api/transfer/{action}", post(transfer_post))
            .layer(DefaultBodyLimit::max(32 * 1024 * 1024))
            .route_layer(middleware::from_fn_with_state(app.clone(), transfer_guard)),
    );
    if app.device {
        routes = routes
            .route(
                "/api/device/update",
                get(device_update_info).post(device_update_offer),
            )
            .route(
                "/api/device/update/chunks/{digest}/{index}",
                get(device_update_chunk),
            )
            .route("/api/device/activate", post(activate))
            .route("/api/enrollment/claim", post(claim))
            .route("/api/enrollment/status", post(enrollment_status))
            .route("/api/enrollment/cancel", post(cancel_enrollment))
            .route("/api/device/revoke-self", post(revoke_self));
    }
    if !app.device {
        routes = routes
            .route("/downloads/android", get(android_download_info))
            .route("/downloads/field-notes.apk", get(android_apk))
            .route("/downloads/field-notes.apk.sha256", get(android_checksum))
            .route("/downloads/field-notes.apk.signer.txt", get(android_signer))
            .route("/downloads/legacy/{name}", get(android_legacy))
            .route("/api/account/password", post(change_password))
            .route("/api/enrollment/invitations", post(invite))
            .route("/api/enrollment/tunnel-invitations", post(tunnel_invite))
            .route("/api/enrollment/devices", get(devices))
            .route("/api/enrollment/devices/{id}/approve", post(approve))
            .route("/api/enrollment/devices/{id}/revoke", post(revoke_device))
            .route("/api/enrollment/devices/{id}/purge", post(purge_device))
            .route("/api/enrollment/claim", post(claim))
            .route("/api/enrollment/status", post(enrollment_status))
            .route("/api/enrollment/cancel", post(cancel_enrollment))
            .route("/api/admin", get(admin_get).post(admin_post))
            .route("/api/admin/backup", get(backup))
            .route(
                "/",
                get(|| async { Html(include_str!("../../admin/index.html")) }),
            )
            .route(
                "/assignments.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/assignments.js"),
                    )
                }),
            )
            .route(
                "/lists.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/lists.js"),
                    )
                }),
            )
            .route(
                "/projects.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/projects.js"),
                    )
                }),
            )
            .route(
                "/holidays.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/holidays.js"),
                    )
                }),
            )
            .route(
                "/editor-layout.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/editor-layout.js"),
                    )
                }),
            )
            .route(
                "/clock-health.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/clock-health.js"),
                    )
                }),
            )
            .route(
                "/organization.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/organization.js"),
                    )
                }),
            )
            .route(
                "/reminder-timing.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/reminder-timing.js"),
                    )
                }),
            )
            .route(
                "/reminders.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/reminders.js"),
                    )
                }),
            )
            .route(
                "/recovery.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/recovery.js"),
                    )
                }),
            )
            .route(
                "/history.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/history.js"),
                    )
                }),
            )
            .route(
                "/archive.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/archive.js"),
                    )
                }),
            )
            .route(
                "/archive-zip.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/vendor/fflate-0.8.2.js"),
                    )
                }),
            )
            .route(
                "/item-context-data.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/item-context-data.js"),
                    )
                }),
            )
            .route(
                "/record-types.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/record-types.js"),
                    )
                }),
            )
            .route(
                "/stores.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/stores.js"),
                    )
                }),
            )
            .route(
                "/cooking.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/cooking.js"),
                    )
                }),
            )
            .route(
                "/meals.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/meals.js"),
                    )
                }),
            )
            .route(
                "/recurrence.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/recurrence.js"),
                    )
                }),
            )
            .route(
                "/sounds/v2/{name}",
                get(
                    |axum::extract::Path(name): axum::extract::Path<String>| async move {
                        match crate::sounds::lossless(&name) {
                            Some(b) => ([("content-type", "audio/flac")], b).into_response(),
                            None => StatusCode::NOT_FOUND.into_response(),
                        }
                    },
                ),
            )
            .route(
                "/sounds/v1/{name}",
                get(
                    |axum::extract::Path(name): axum::extract::Path<String>| async move {
                        let bytes = crate::sounds::get(&name);
                        match bytes {
                            Some(b) => ([("content-type", "audio/wav")], b).into_response(),
                            None => StatusCode::NOT_FOUND.into_response(),
                        }
                    },
                ),
            )
            .route(
                "/calendar.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/calendar.js"),
                    )
                }),
            )
            .route(
                "/management.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/management.js"),
                    )
                }),
            )
            .route(
                "/planning.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/planning.js"),
                    )
                }),
            )
            .route(
                "/app.js",
                get(|| async {
                    (
                        [("content-type", "text/javascript; charset=utf-8")],
                        include_str!("../../admin/app.js"),
                    )
                }),
            )
            .route(
                "/app.css",
                get(|| async {
                    (
                        [("content-type", "text/css; charset=utf-8")],
                        include_str!("../../admin/app.css"),
                    )
                }),
            )
            .route(
                "/field-notes-icon.svg",
                get(|| async {
                    (
                        [("content-type", "image/svg+xml")],
                        include_str!("../../admin/field-notes-icon.svg"),
                    )
                }),
            );
    }
    routes
        .layer(DefaultBodyLimit::max(6_500_000))
        .layer(middleware::from_fn_with_state(app.clone(), secure))
        .with_state(app)
}

#[cfg(test)]
mod origin_tests {
    use super::*;

    fn check(uri: &str, host: Option<&str>, origin: Option<&str>, dev: bool) -> bool {
        let mut builder = Request::builder().uri(uri);
        if let Some(host) = host {
            builder = builder.header(HOST, host);
        }
        if let Some(origin) = origin {
            builder = builder.header(ORIGIN, origin);
        }
        origin_allowed(&builder.body(Body::empty()).unwrap(), dev)
    }

    #[test]
    fn permits_matching_ip_and_dns_aliases_without_configured_origin() {
        for host in [
            "192.168.1.10:9443",
            "notes.home.arpa:9443",
            "planner.home.arpa:9443",
        ] {
            assert!(check(
                "/api/session",
                Some(host),
                Some(&format!("https://{host}")),
                false
            ));
        }
        assert!(check(
            "/api/session",
            Some("NOTES.Home.ARPA:9443"),
            Some("https://notes.home.arpa:9443"),
            false
        ));
        assert!(check(
            "/api/session",
            Some("notes.home.arpa:443"),
            Some("https://notes.home.arpa"),
            false
        ));
        assert!(check(
            "/api/session",
            Some("notes.home.arpa"),
            Some("https://notes.home.arpa:443"),
            false
        ));
        assert!(check(
            "/api/session",
            Some("notes.home.arpa:00443"),
            Some("https://notes.home.arpa"),
            false
        ));
        assert!(check(
            "/api/session",
            Some("[2001:0db8::1]:9443"),
            Some("https://[2001:db8::1]:9443"),
            false
        ));
        assert!(check(
            "/api/session",
            Some("127.0.0.1:8787"),
            Some("http://127.0.0.1:8787"),
            true
        ));
    }

    #[test]
    fn supports_http2_authority_and_checks_conflicting_host_headers() {
        assert!(check(
            "https://notes.home.arpa:9443/api/session",
            None,
            Some("https://notes.home.arpa:9443"),
            false
        ));
        assert!(check(
            "https://notes.home.arpa:9443/api/session",
            Some("NOTES.HOME.ARPA:9443"),
            Some("https://notes.home.arpa:9443"),
            false
        ));
        assert!(!check(
            "https://notes.home.arpa:9443/api/session",
            Some("other.home.arpa:9443"),
            Some("https://notes.home.arpa:9443"),
            false
        ));
        assert!(!check(
            "http://notes.home.arpa:9443/api/session",
            None,
            Some("https://notes.home.arpa:9443"),
            false
        ));
        assert!(!check(
            "https://notes.home.arpa:9443/api/session",
            None,
            Some("http://notes.home.arpa:9443"),
            false
        ));
        let mut duplicate = Request::builder()
            .uri("/api/session")
            .header(HOST, "notes.home.arpa:9443")
            .header(ORIGIN, "https://notes.home.arpa:9443")
            .body(Body::empty())
            .unwrap();
        duplicate
            .headers_mut()
            .append(HOST, HeaderValue::from_static("notes.home.arpa:9443"));
        assert!(!origin_allowed(&duplicate, false));
    }

    #[test]
    fn refuses_cross_origin_and_malformed_origins_or_authorities() {
        let host = Some("notes.home.arpa:9443");
        for origin in [
            "https://attacker.invalid:9443",
            "https://notes.home.arpa:9444",
            "http://notes.home.arpa:9443",
            "https://notes.home.arpa:9443/",
            "https://user@notes.home.arpa:9443",
            "https://notes.home.arpa:99999",
            "null",
            "https://notes.home.arpa:9443, https://notes.home.arpa:9443",
        ] {
            assert!(
                !check("/api/session", host, Some(origin), false),
                "{origin}"
            );
        }
        for bad_host in [
            "",
            ":9443",
            "notes.home.arpa:",
            "notes.home.arpa:abc",
            "notes.home.arpa:65536",
            "user@notes.home.arpa:9443",
            "notes.home.arpa/path",
            "[not-ipv6]:9443",
        ] {
            assert!(
                !check(
                    "/api/session",
                    Some(bad_host),
                    Some("https://notes.home.arpa:9443"),
                    false
                ),
                "{bad_host}"
            );
        }
        assert!(!check(
            "/api/session",
            None,
            Some("https://notes.home.arpa:9443"),
            false
        ));
        let mut forwarded = Request::builder()
            .uri("/api/session")
            .header("x-forwarded-host", "notes.home.arpa:9443")
            .header("x-forwarded-proto", "https")
            .header(ORIGIN, "https://notes.home.arpa:9443")
            .body(Body::empty())
            .unwrap();
        assert!(!origin_allowed(&forwarded, false));
        forwarded
            .headers_mut()
            .insert(HOST, HeaderValue::from_static("notes.home.arpa:9443"));
        forwarded.headers_mut().append(
            ORIGIN,
            HeaderValue::from_static("https://notes.home.arpa:9443"),
        );
        assert!(!origin_allowed(&forwarded, false));
        assert!(
            check("/api/session", None, None, false),
            "requests without Origin retain existing behavior"
        );
    }
}
