//! Fixed public APK assets on the management LAN; never arbitrary file paths.
use crate::store::Fault;
use axum::{body::Body, http::HeaderValue, response::Response};
use serde_json::{json, Value};
use sha2::{Digest, Sha256};
use std::{io::Read, path::PathBuf, sync::Arc};
use tokio::io::{AsyncReadExt, AsyncSeekExt};
pub const CHUNK_SIZE: u64 = 256 * 1024;
/// Public signing certificates whose private keys no longer exist. Android
/// installs an update only when its signer matches the installed app, so no
/// server can offer these phones an in-place update. They need a fresh
/// installation and pairing after their work is synced (docs/UPDATES.md).
pub const RETIRED_SIGNERS: &[&str] =
    &["e5d93fbb7b98f02f94a3ed6c35ce35e64d07d4adadcc698fa7b0099c8e0fb488"];
#[derive(Clone)]
pub struct Downloads {
    root: PathBuf,
    pub info: Value,
    size: u64,
    slots: Arc<tokio::sync::Semaphore>,
    legacy: Option<Box<Downloads>>,
}
impl Downloads {
    pub fn load(root: PathBuf) -> Result<Self, String> {
        let mut result = Self::load_single(root.clone())?;
        if root.join("legacy").exists() {
            let mut legacy = Self::load_single(root.join("legacy"))?;
            if legacy.info["version"] != result.info["version"]
                || legacy.info["version_code"] != result.info["version_code"]
                || legacy.info["signer_sha256"] == result.info["signer_sha256"]
            {
                return Err("Compatibility APK must match the release and retain its original distinct signer".into());
            }
            legacy.slots = result.slots.clone();
            result.legacy = Some(Box::new(legacy));
        }
        Ok(result)
    }
    fn load_single(root: PathBuf) -> Result<Self, String> {
        let info: Value = serde_json::from_slice(
            &std::fs::read(root.join("android.json")).map_err(|_| "Missing APK metadata")?,
        )
        .map_err(|_| "Invalid APK metadata")?;
        let version = info["version"].as_str().unwrap_or("");
        let parts: Vec<_> = version.split('.').collect();
        if version.len() > 32
            || parts.len() != 3
            || parts
                .iter()
                .any(|p| p.is_empty() || p.parse::<u32>().is_err())
            || info
                .get("wire_protocol")
                .is_some_and(|p| p.as_u64() != Some(1))
            || info["architecture"] != "arm64-v8a"
            || !matches!(info["signing"].as_str(), Some("development" | "release"))
        {
            return Err("APK metadata has an unsupported version, protocol or architecture".into());
        }
        let mut file =
            std::fs::File::open(root.join("field-notes.apk")).map_err(|_| "Missing bundled APK")?;
        let size = file
            .metadata()
            .map_err(|_| "APK metadata unavailable")?
            .len();
        if size == 0 || size > 150 * 1024 * 1024 {
            return Err("APK exceeds download bound".into());
        }
        let mut hash = Sha256::new();
        let mut buffer = [0; 65536];
        loop {
            let n = file.read(&mut buffer).map_err(|_| "APK read failed")?;
            if n == 0 {
                break;
            }
            hash.update(&buffer[..n]);
        }
        if info["sha256"] != hex::encode(hash.finalize()) {
            return Err("Bundled APK checksum mismatch".into());
        }
        Ok(Self {
            root,
            info,
            size,
            slots: Arc::new(tokio::sync::Semaphore::new(4)),
            legacy: None,
        })
    }
    pub async fn file(&self, name: &str) -> Result<Response, Fault> {
        let permit = self
            .slots
            .clone()
            .try_acquire_owned()
            .map_err(|_| Fault(429, "Too many downloads; retry shortly".into()))?;
        let mime = match name {
            "field-notes.apk" => "application/vnd.android.package-archive",
            "field-notes.apk.sha256" | "field-notes.apk.signer.txt" => "text/plain; charset=utf-8",
            _ => return Err(Fault(404, "Download not found".into())),
        };
        let file = tokio::fs::File::open(self.root.join(name))
            .await
            .map_err(|_| Fault(404, "Download unavailable".into()))?;
        let length = file
            .metadata()
            .await
            .map_err(|_| Fault(503, "Download unavailable".into()))?
            .len();
        let stream =
            futures_util::stream::try_unfold((file, permit), |(mut file, permit)| async move {
                let mut bytes = vec![0; 65536];
                let n = file.read(&mut bytes).await?;
                if n == 0 {
                    Ok::<_, std::io::Error>(None)
                } else {
                    bytes.truncate(n);
                    Ok(Some((bytes, (file, permit))))
                }
            });
        let mut response = Response::new(Body::from_stream(stream));
        response
            .headers_mut()
            .insert("content-type", HeaderValue::from_static(mime));
        response.headers_mut().insert(
            "content-length",
            HeaderValue::from_str(&length.to_string())
                .map_err(|_| Fault(500, "Download failed".into()))?,
        );
        response.headers_mut().insert(
            "content-disposition",
            HeaderValue::from_str(&format!("attachment; filename=\"{name}\""))
                .map_err(|_| Fault(500, "Download failed".into()))?,
        );
        Ok(response)
    }
    pub fn metadata(&self) -> Value {
        json!({"available":true,"artifact":self.info,"legacy_artifact":self.legacy.as_ref().map(|v|&v.info),"matching_server_release":self.info["version"]==env!("CARGO_PKG_VERSION")})
    }
    pub fn update_metadata(&self) -> Value {
        json!({"available":true,"artifact":self.info,"package":"org.fieldnotes.app","size":self.size,"chunk_size":CHUNK_SIZE,"protocol":1})
    }
    pub fn update_for_signer(&self, signer: Option<&str>) -> Value {
        let choice = match signer {
            None => self.legacy.as_deref().unwrap_or(self),
            Some(value) if self.info["signer_sha256"].as_str() == Some(value) => self,
            Some(value) => match self
                .legacy
                .as_deref()
                .filter(|v| v.info["signer_sha256"].as_str() == Some(value))
            {
                Some(legacy) => legacy,
                None => return self.signer_unavailable(value),
            },
        };
        let mut value = choice.update_metadata();
        value["distribution"] = json!(if std::ptr::eq(choice, self) {
            "official"
        } else {
            "compatibility"
        });
        value
    }
    /// Older clients show `message` as given, so it carries the whole answer.
    /// `reason` stays `signer_unavailable` because those clients only
    /// recognise that value; `signer_status` tells newer ones why.
    fn signer_unavailable(&self, signer: &str) -> Value {
        let version = self.info["version"].as_str().unwrap_or("the new version");
        let (status, message) = if RETIRED_SIGNERS.contains(&signer) {
            ("retired", format!("This app was installed from the Field Notes 0.11 public APK. Its signing key was retired and no longer exists, and Android only installs updates signed with the same key, so {version} cannot replace it in place. This app, its pairing and your saved work keep working. To move to {version}: wait until this phone has no queued changes, revoke it in Management, uninstall Field Notes, install the APK from the server's Android app download and pair it again."))
        } else {
            ("unknown", format!("This app's signing key does not match {version} on this server, and Android only installs updates signed with the same key. Keep this app, its pairing and your saved work. The administrator needs the original signing key to build a matching compatibility APK."))
        };
        json!({"available":false,"reason":"signer_unavailable","signer_status":status,"offered_code":self.info["version_code"],"offered_version":self.info["version"],"message":message})
    }
    pub async fn legacy_file(&self, name: &str) -> Result<Response, Fault> {
        self.legacy
            .as_ref()
            .ok_or(Fault(
                404,
                "No compatibility APK is needed or installed".into(),
            ))?
            .file(name)
            .await
    }
    pub async fn chunk(&self, digest: &str, index: u64) -> Result<Response, Fault> {
        if self.info["sha256"].as_str() == Some(digest) {
            return self.chunk_file(digest, index).await;
        }
        if let Some(legacy) = self
            .legacy
            .as_deref()
            .filter(|v| v.info["sha256"].as_str() == Some(digest))
        {
            return legacy.chunk_file(digest, index).await;
        }
        Err(Fault(
            409,
            "Server APK changed. Check for updates again".into(),
        ))
    }
    async fn chunk_file(&self, digest: &str, index: u64) -> Result<Response, Fault> {
        if self.info["sha256"].as_str() != Some(digest) {
            return Err(Fault(
                409,
                "Server APK changed. Check for updates again".into(),
            ));
        }
        let offset = index
            .checked_mul(CHUNK_SIZE)
            .filter(|v| *v < self.size)
            .ok_or(Fault(404, "Update chunk not found".into()))?;
        let permit = self
            .slots
            .clone()
            .try_acquire_owned()
            .map_err(|_| Fault(429, "Too many downloads; retry shortly".into()))?;
        let mut file = tokio::fs::File::open(self.root.join("field-notes.apk"))
            .await
            .map_err(|_| Fault(503, "Update unavailable".into()))?;
        file.seek(std::io::SeekFrom::Start(offset))
            .await
            .map_err(|_| Fault(503, "Update unavailable".into()))?;
        let length = CHUNK_SIZE.min(self.size - offset);
        let stream = futures_util::stream::try_unfold(
            (file.take(length), permit),
            |(mut file, permit)| async move {
                let mut bytes = vec![0; 65536];
                let n = file.read(&mut bytes).await?;
                if n == 0 {
                    Ok::<_, std::io::Error>(None)
                } else {
                    bytes.truncate(n);
                    Ok(Some((bytes, (file, permit))))
                }
            },
        );
        let mut response = Response::new(Body::from_stream(stream));
        response.headers_mut().insert(
            "content-type",
            HeaderValue::from_static("application/octet-stream"),
        );
        response.headers_mut().insert(
            "content-length",
            HeaderValue::from_str(&length.to_string())
                .map_err(|_| Fault(500, "Update unavailable".into()))?,
        );
        Ok(response)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    struct Fixture(PathBuf);
    impl Fixture {
        fn new() -> Self {
            let root = std::env::temp_dir()
                .join(format!("field-notes-downloads-{}", crate::crypto::token()));
            std::fs::create_dir(&root).unwrap();
            let bytes = b"PK public binary fixture";
            std::fs::write(root.join("field-notes.apk"), bytes).unwrap();
            std::fs::write(root.join("android.json"),json!({"version":env!("CARGO_PKG_VERSION"),"architecture":"arm64-v8a","signing":"development","sha256":crate::crypto::digest(bytes)}).to_string()).unwrap();
            Self(root)
        }
    }
    impl Drop for Fixture {
        fn drop(&mut self) {
            let _ = std::fs::remove_dir_all(&self.0);
        }
    }
    #[test]
    fn retired_public_signer_is_told_to_reinstall_not_to_wait() {
        let f = Fixture::new();
        let d = Downloads::load(f.0.clone()).unwrap();
        let retired = d.update_for_signer(Some(RETIRED_SIGNERS[0]));
        assert_eq!(retired["available"], false);
        assert_eq!(retired["reason"], "signer_unavailable");
        assert_eq!(retired["signer_status"], "retired");
        let message = retired["message"].as_str().unwrap();
        for part in [
            "retired",
            "no queued changes",
            "revoke",
            "uninstall",
            "pair it again",
            env!("CARGO_PKG_VERSION"),
        ] {
            assert!(message.contains(part), "{part} missing from {message}");
        }
        let unknown = d.update_for_signer(Some(&"c".repeat(64)));
        assert_eq!(unknown["reason"], "signer_unavailable");
        assert_eq!(unknown["signer_status"], "unknown");
        let message = unknown["message"].as_str().unwrap();
        assert!(
            !message.contains("uninstall"),
            "only a retired key means reinstalling: {message}"
        );
        assert!(message.contains("original signing key"));
    }
    #[test]
    fn mismatched_bytes_are_never_offered() {
        let f = Fixture::new();
        assert!(Downloads::load(f.0.clone()).is_ok());
        std::fs::write(f.0.join("field-notes.apk"), b"altered").unwrap();
        assert!(Downloads::load(f.0.clone()).is_err());
    }
    #[tokio::test]
    async fn download_permits_live_until_body_drop() {
        let f = Fixture::new();
        let d = Downloads::load(f.0.clone()).unwrap();
        let mut responses = Vec::new();
        for _ in 0..4 {
            responses.push(d.file("field-notes.apk").await.unwrap());
        }
        assert!(matches!(
            d.file("field-notes.apk").await,
            Err(Fault(429, _))
        ));
        responses.pop();
        assert!(d.file("field-notes.apk").await.is_ok());
    }
}
