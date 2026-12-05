//! Android profile companions: Field Notes installed in another Android user
//! profile (work profile, a GrapheneOS secondary user) on the same physical
//! phone. Each companion is an ordinary key-bound tunnel installation with its
//! own WireGuard key, /32 address, invitation and session. The link only groups
//! it under its phone, bounds how many profiles a phone has, and lets an
//! administrator revoke the whole phone in one explicit step.
//!
//! Field Notes pulls from the server and never pushes to phones, so nothing
//! tracks which profile is in use or relays activity between profiles. The
//! invitation format is unchanged: the server records the link and tells the
//! companion at activation, which older APKs ignore.
use super::*;

/// Profiles per phone, not counting the phone's main profile.
pub(super) const MAX_COMPANIONS: usize = 8;
/// States that still hold, or may still receive, an address and a session.
pub(super) const LIVE: [&str; 5] = [
    "invited",
    "pending_approval",
    "provisioning",
    "ready",
    "active",
];

/// What an administrator asked for: the phone's device id and a profile label.
#[derive(Clone, PartialEq, Eq, Debug)]
pub(super) struct CompanionRequest {
    pub phone: String,
    pub profile: String,
}

impl CompanionRequest {
    pub fn stored(&self) -> Value {
        json!({"phone":self.phone,"profile":self.profile})
    }
    pub fn from_stored(data: &Value) -> Option<Self> {
        Some(Self {
            phone: data["companion"]["phone"].as_str()?.to_owned(),
            profile: data["companion"]["profile"].as_str()?.to_owned(),
        })
    }
}

/// Shape checks only; `check_companion_parent` validates against the database.
pub(super) fn companion_request(input: &Value) -> Result<Option<CompanionRequest>> {
    match (input.get("companion_of"), input.get("profile")) {
        (None, None) => Ok(None),
        (Some(_), Some(_)) => {
            let phone = text(input, "companion_of", 36)?;
            valid_id(&phone)?;
            let profile = text(input, "profile", 40)?;
            if profile.chars().any(char::is_control) {
                return fail(400, "Use a short profile name without control characters");
            }
            Ok(Some(CompanionRequest { phone, profile }))
        }
        _ => fail(
            400,
            "An Android profile needs both its phone and a profile name",
        ),
    }
}

impl Store {
    /// The phone must belong to the same account, be paired and active, and
    /// not itself be a companion. Call inside the issuing transaction so the
    /// per-phone limit cannot be raced.
    pub(super) fn check_companion_parent(
        &self,
        request: &CompanionRequest,
        user: &str,
    ) -> Result<()> {
        let phone = self.device(&request.phone)?;
        if phone.user != user {
            return fail(
                409,
                "An Android profile must use the same account as its phone",
            );
        }
        if phone.data.get("companion").is_some() {
            return fail(
                409,
                "Add profiles to the phone itself, not to another profile",
            );
        }
        if phone.state != "active" {
            return fail(
                409,
                "Finish pairing the phone's main profile before adding another profile",
            );
        }
        if self.live_companions(&phone.id)?.len() >= MAX_COMPANIONS {
            return fail(
                429,
                "This phone already has 8 other profiles. Revoke one before adding another",
            );
        }
        Ok(())
    }

    /// Companions linked to a phone, in any state. The link is sealed in the
    /// device record, so this opens only the same account's devices.
    pub(super) fn companions_of(&self, phone: &str) -> Result<Vec<Device>> {
        let ids = self
            .db
            .prepare("SELECT d.id FROM devices d JOIN devices p ON p.user_id=d.user_id WHERE p.id=?1 AND d.id<>?1 ORDER BY d.rowid")?
            .query_map([phone], |r| r.get::<_, String>(0))?
            .collect::<std::result::Result<Vec<_>, _>>()?;
        let mut linked = vec![];
        for id in ids {
            let device = self.device(&id)?;
            if device.data["companion"]["phone"] == phone {
                linked.push(device);
            }
        }
        Ok(linked)
    }

    pub(super) fn live_companions(&self, phone: &str) -> Result<Vec<Device>> {
        Ok(self
            .companions_of(phone)?
            .into_iter()
            .filter(|d| LIVE.contains(&d.state.as_str()))
            .collect())
    }

    /// Activation tells a companion which profile it is, so the app can start
    /// with low-traffic defaults. Older APKs ignore the extra field.
    pub(super) fn companion_activation(&self, data: &Value) -> Result<Option<Value>> {
        let Some(link) = CompanionRequest::from_stored(data) else {
            return Ok(None);
        };
        let phone: Option<String> = self
            .db
            .query_row("SELECT name FROM devices WHERE id=?", [&link.phone], |r| {
                r.get(0)
            })
            .optional()?;
        Ok(Some(
            json!({"profile":link.profile,"phone":phone.unwrap_or_default()}),
        ))
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use crate::store::enrollment::tests::{ack, setup};

    fn payload(value: &Value) -> Value {
        serde_json::from_slice(
            &URL_SAFE_NO_PAD
                .decode(value["code"].as_str().unwrap().split('#').nth(1).unwrap())
                .unwrap(),
        )
        .unwrap()
    }

    /// Issue, claim, approve, acknowledge and activate a key-bound installation.
    fn pair(s: &mut Store, admin: &str, mut input: Value, key: u8) -> (String, IpAddr, Value) {
        input["public_key"] = json!(STANDARD.encode([key; 32]));
        let issued = s.tunnel_invitation(admin, input).unwrap();
        let data = payload(&issued);
        let id = issued["device_id"].as_str().unwrap().to_owned();
        let peer: IpAddr = data["tunnel"]["address"]
            .as_str()
            .unwrap()
            .trim_end_matches("/32")
            .parse()
            .unwrap();
        let claim = json!({"token":data["token"],"public_key":data["tunnel"]["public_key"],"claim_secret":crypto::token(),"name":format!("Install {key}")});
        s.authorize_enrollment_source(&claim, peer, true).unwrap();
        let claimed = s.enrollment_claim(claim, &peer.to_string()).unwrap();
        ack(s);
        s.enrollment_approve(admin, &id, claimed["verification"].as_str().unwrap())
            .unwrap();
        ack(s);
        s.reconcile_peers().unwrap();
        let ready = s.device(&id).unwrap();
        assert_eq!(ready.state, "ready");
        let active = s
            .activate_device(
                json!({"id":id,"activation_secret":ready.data["activation_secret"]}),
                peer,
            )
            .unwrap();
        (id, peer, active)
    }

    fn invite(
        s: &mut Store,
        admin: &str,
        user: &str,
        phone: &str,
        profile: &str,
        key: u8,
    ) -> Result<Value> {
        s.tunnel_invitation(
            admin,
            json!({"user_id":user,"public_key":STANDARD.encode([key;32]),"companion_of":phone,"profile":profile}),
        )
    }

    #[test]
    fn companions_need_the_same_account_an_active_phone_and_no_nesting() {
        let (_dir, mut s, owner, actor) = setup();
        let me = actor.user_id.clone();
        let (phone, _, active) = pair(&mut s, &owner, json!({"user_id":me}), 80);
        assert!(active.get("companion").is_none());
        let member = s
            .create_user("Member", "disposable-member-password", "member")
            .unwrap();
        // Another account cannot hang a profile off this phone.
        assert_eq!(
            invite(&mut s, &owner, &member, &phone, "Work", 81)
                .unwrap_err()
                .0,
            409
        );
        // Both fields or neither; bounded, printable names; no extra fields.
        let key = STANDARD.encode([82; 32]);
        for bad in [
            json!({"user_id":me,"public_key":key,"profile":"Work"}),
            json!({"user_id":me,"public_key":key,"companion_of":phone}),
            json!({"user_id":me,"public_key":key,"companion_of":phone,"profile":"x".repeat(41)}),
            json!({"user_id":me,"public_key":key,"companion_of":phone,"profile":"Work\u{7}"}),
            json!({"user_id":me,"public_key":key,"companion_of":"not-an-id","profile":"Work"}),
            json!({"user_id":me,"public_key":key,"companion_of":phone,"profile":"Work","focus":true}),
        ] {
            assert_eq!(s.tunnel_invitation(&owner, bad).unwrap_err().0, 400);
        }
        assert_eq!(
            invite(&mut s, &owner, &me, &id(), "Work", 82)
                .unwrap_err()
                .0,
            404
        );
        // A phone still waiting for its own pairing cannot take profiles yet.
        let waiting = s
            .tunnel_invitation(
                &owner,
                json!({"user_id":me,"public_key":STANDARD.encode([83;32])}),
            )
            .unwrap();
        let waiting = waiting["device_id"].as_str().unwrap();
        assert_eq!(
            invite(&mut s, &owner, &me, waiting, "Work", 84)
                .unwrap_err()
                .0,
            409
        );
        // Profiles hang off the phone, never off another profile.
        let (work, _, activated) = pair(
            &mut s,
            &owner,
            json!({"user_id":me,"companion_of":phone,"profile":"Work"}),
            85,
        );
        assert_eq!(activated["companion"]["profile"], "Work");
        assert_eq!(activated["companion"]["phone"], "Install 80");
        assert_eq!(
            invite(&mut s, &owner, &me, &work, "Nested", 86)
                .unwrap_err()
                .0,
            409
        );
        // The invitation itself keeps the format older APKs accept.
        let issued = invite(&mut s, &owner, &me, &phone, "Private", 87).unwrap();
        let mut fields: Vec<_> = payload(&issued)
            .as_object()
            .unwrap()
            .keys()
            .cloned()
            .collect();
        fields.sort();
        assert_eq!(
            fields,
            ["ca", "expires", "role", "token", "tunnel", "url", "user", "version"]
        );
        // Re-displaying a pending invitation keeps its profile; changing it is refused.
        assert_eq!(
            invite(&mut s, &owner, &me, &phone, "Private", 87).unwrap()["code"],
            issued["code"]
        );
        assert_eq!(
            invite(&mut s, &owner, &me, &phone, "Banking", 87)
                .unwrap_err()
                .0,
            409
        );
        assert_eq!(
            s.tunnel_invitation(
                &owner,
                json!({"user_id":me,"public_key":STANDARD.encode([87;32])})
            )
            .unwrap_err()
            .0,
            409
        );
        // Overview groups companions under their phone.
        let overview = s.enrollment_overview(&owner).unwrap();
        let find = |id: &str| {
            overview["devices"]
                .as_array()
                .unwrap()
                .iter()
                .find(|d| d["id"] == id)
                .unwrap()
                .clone()
        };
        assert_eq!(find(&work)["companion_of"], phone);
        assert_eq!(find(&work)["profile"], "Work");
        assert!(find(&phone)["companion_of"].is_null());
    }

    #[test]
    fn a_phone_holds_at_most_eight_live_profiles_and_a_revoked_one_frees_a_place() {
        let (_dir, mut s, owner, actor) = setup();
        let me = actor.user_id.clone();
        let (phone, _, _) = pair(&mut s, &owner, json!({"user_id":me}), 90);
        let mut first = String::new();
        for n in 0..MAX_COMPANIONS as u8 {
            let issued = invite(
                &mut s,
                &owner,
                &me,
                &phone,
                &format!("Profile {n}"),
                100 + n,
            )
            .unwrap();
            if n == 0 {
                first = issued["device_id"].as_str().unwrap().to_owned();
            }
        }
        assert_eq!(
            invite(&mut s, &owner, &me, &phone, "One too many", 120)
                .unwrap_err()
                .0,
            429
        );
        // A rejected issue leaves no row or reservation behind.
        let rows = |s: &Store| {
            s.db.query_row("SELECT COUNT(*) FROM devices", [], |r| r.get::<_, i64>(0))
                .unwrap()
        };
        assert_eq!(rows(&s), 1 + MAX_COMPANIONS as i64);
        s.enrollment_revoke(&owner, &first, json!({})).unwrap();
        invite(&mut s, &owner, &me, &phone, "Replacement", 120).unwrap();
    }

    #[test]
    fn revoking_a_phone_with_profiles_needs_an_explicit_choice_and_profiles_revoke_alone() {
        let (_dir, mut s, owner, actor) = setup();
        let me = actor.user_id.clone();
        let (phone, phone_peer, phone_active) = pair(&mut s, &owner, json!({"user_id":me}), 130);
        let (work, work_peer, work_active) = pair(
            &mut s,
            &owner,
            json!({"user_id":me,"companion_of":phone,"profile":"Work"}),
            131,
        );
        let pending = invite(&mut s, &owner, &me, &phone, "Private", 132).unwrap();
        let pending = pending["device_id"].as_str().unwrap().to_owned();
        let phone_token = phone_active["token"].as_str().unwrap();
        let work_token = work_active["token"].as_str().unwrap();

        // Without a choice nothing changes; malformed choices are rejected.
        assert_eq!(
            s.enrollment_revoke(&owner, &phone, json!({}))
                .unwrap_err()
                .0,
            409
        );
        for input in [json!({"include_companions":"yes"}), json!({"other":true})] {
            assert_eq!(
                s.enrollment_revoke(&owner, &phone, input).unwrap_err().0,
                400
            );
        }
        s.authorize_device(phone_token, phone_peer).unwrap();
        s.authorize_device(work_token, work_peer).unwrap();
        assert_eq!(s.device(&pending).unwrap().state, "invited");

        // A profile can be disconnected on its own; the phone keeps working.
        let fresh = |s: &mut Store, key: u8| {
            let (id, peer, active) = pair(
                s,
                &owner,
                json!({"user_id":me,"companion_of":phone,"profile":format!("P{key}")}),
                key,
            );
            (id, peer, active["token"].as_str().unwrap().to_owned())
        };
        let (alone, _, alone_token) = fresh(&mut s, 133);
        s.enrollment_revoke(&owner, &alone, json!({})).unwrap();
        assert!(s.actor(&alone_token).is_err());
        s.authorize_device(phone_token, phone_peer).unwrap();

        // Keeping the profiles revokes only the main profile.
        let (kept_phone, _, _) = pair(&mut s, &owner, json!({"user_id":me}), 134);
        let (kept, kept_work_peer, kept_active) = pair(
            &mut s,
            &owner,
            json!({"user_id":me,"companion_of":kept_phone,"profile":"Work"}),
            135,
        );
        let kept_result = s
            .enrollment_revoke(&owner, &kept_phone, json!({"include_companions":false}))
            .unwrap();
        assert_eq!(kept_result["companions_revoked"], 0);
        assert_eq!(s.device(&kept_phone).unwrap().state, "revoking");
        s.authorize_device(kept_active["token"].as_str().unwrap(), kept_work_peer)
            .unwrap();
        assert_eq!(s.device(&kept).unwrap().state, "active");

        // Including them revokes every live profile, pending ones included.
        let result = s
            .enrollment_revoke(&owner, &phone, json!({"include_companions":true}))
            .unwrap();
        assert_eq!(result["companions_revoked"], 2);
        assert!(s.actor(phone_token).is_err());
        assert!(s.actor(work_token).is_err());
        for id in [&phone, &work, &pending] {
            assert_eq!(s.device(id).unwrap().state, "revoking");
        }
        // Retrying after the phone is already being revoked is harmless.
        assert_eq!(
            s.enrollment_revoke(&owner, &phone, json!({})).unwrap()["state"],
            "revoking"
        );
        let audits: i64 =
            s.db.query_row(
                "SELECT COUNT(*) FROM audit WHERE action='device.revoke'",
                [],
                |r| r.get(0),
            )
            .unwrap();
        assert_eq!(audits, 5);
        // Addresses come back only after the host acknowledges peer removal.
        assert!(s.device(&work).unwrap().address.is_some());
        ack(&s);
        s.reconcile_peers().unwrap();
        for id in [&phone, &work, &pending] {
            assert_eq!(s.device(id).unwrap().state, "revoked");
            assert!(s.device(id).unwrap().address.is_none());
        }
        // A revoked phone cannot take new profiles.
        assert_eq!(
            invite(&mut s, &owner, &me, &phone, "Later", 136)
                .unwrap_err()
                .0,
            409
        );
    }

    #[test]
    fn an_admin_cannot_add_or_cascade_profiles_for_an_owner_phone() {
        let (_dir, mut s, owner, actor) = setup();
        let me = actor.user_id.clone();
        let (phone, _, _) = pair(&mut s, &owner, json!({"user_id":me}), 140);
        let (work, _, _) = pair(
            &mut s,
            &owner,
            json!({"user_id":me,"companion_of":phone,"profile":"Work"}),
            141,
        );
        s.create_user("Admin", "disposable-admin-password", "admin")
            .unwrap();
        let (admin, admin_actor) = s
            .login("Admin", "disposable-admin-password", "Test", "127.0.0.1")
            .unwrap();
        // Without recent reauthentication nothing is allowed.
        assert_eq!(
            invite(&mut s, &admin, &me, &phone, "Private", 142)
                .unwrap_err()
                .0,
            403
        );
        s.reauthenticate(&admin_actor, "disposable-admin-password")
            .unwrap();
        assert_eq!(
            invite(&mut s, &admin, &me, &phone, "Private", 142)
                .unwrap_err()
                .0,
            403
        );
        assert_eq!(
            s.enrollment_revoke(&admin, &phone, json!({"include_companions":true}))
                .unwrap_err()
                .0,
            403
        );
        assert_eq!(s.device(&work).unwrap().state, "active");
    }

    #[test]
    fn the_sealed_profile_link_survives_a_restart_and_still_guards_revocation() {
        let (dir, mut s, owner, actor) = setup();
        let me = actor.user_id.clone();
        let (phone, _, _) = pair(&mut s, &owner, json!({"user_id":me}), 150);
        let (work, work_peer, work_active) = pair(
            &mut s,
            &owner,
            json!({"user_id":me,"companion_of":phone,"profile":"Work"}),
            151,
        );
        let replay = json!({"id":work,"activation_secret":s.device(&work).unwrap().data["activation_secret"]});
        let (network, status) = (s.network.clone(), s.peer_status.clone());
        drop(s);
        let mut s = Store::open(&dir.0.join("data"), &dir.0.join("master")).unwrap();
        (s.network, s.peer_status, s.development) = (network, status, true);
        // An activation replay after restart returns the same receipt and profile.
        let again = s.activate_device(replay, work_peer).unwrap();
        assert_eq!(again, work_active);
        assert_eq!(again["companion"]["profile"], "Work");
        let overview = s.enrollment_overview(&owner).unwrap();
        let work_row = overview["devices"]
            .as_array()
            .unwrap()
            .iter()
            .find(|d| d["id"] == work.as_str())
            .unwrap()
            .clone();
        assert_eq!(work_row["companion_of"], phone);
        assert_eq!(
            s.enrollment_revoke(&owner, &phone, json!({}))
                .unwrap_err()
                .0,
            409
        );
        s.enrollment_revoke(&owner, &phone, json!({"include_companions":true}))
            .unwrap();
        assert!(s.actor(work_active["token"].as_str().unwrap()).is_err());
    }
}
