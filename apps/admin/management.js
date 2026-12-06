// LAN management views. Authorization and mutations remain server enforced.
// Plain words for the administrative activity log; the raw action stays in
// the row's tooltip and unknown actions show as recorded.
const AUDIT_LABELS = {
  "user.create": "Added a person",
  "user.role": "Changed a role",
  "user.disable": "Disabled a person",
  "user.password": "Reset a password",
  "user.password.reset": "Reset a password",
  "user.password.change": "Changed their password",
  "device.invite": "Created a phone invitation",
  "device.approve": "Approved a phone",
  "device.activate": "Paired a phone",
  "device.revoke": "Revoked a phone",
  "device.revoke-self": "A phone signed itself out",
  "device.purge": "Removed a phone",
  "session.revoke": "Signed out a session",
  "category.create": "Added a category",
  "category.rename": "Renamed a category",
  "category.archive": "Archived a category",
  "category.reopen": "Reopened a category",
  "category.delete": "Deleted a category",
  "category.merge": "Merged categories",
  "category.import": "Imported categories",
  "checkpoint.create": "Saved a content checkpoint",
  "checkpoint.restore": "Restored a content checkpoint",
  "checkpoint.before_restore": "Saved a checkpoint before restoring",
  "checkpoint.delete": "Deleted a content checkpoint",
  "recovery.policy": "Changed history retention",
  "recovery.purge": "Purged retained history",
  "workspace.clear": "Cleared the workspace",
};
function newPasswordFields() {
  return [
    {
      key: "new_password",
      label: "New password (12+ characters)",
      type: "password",
      min: 12,
      max: 256,
      autocomplete: "new-password",
    },
    {
      key: "confirmation",
      label: "Confirm new password",
      type: "password",
      min: 12,
      max: 256,
      autocomplete: "new-password",
    },
  ];
}
function deviceSignOutField() {
  return {
    key: "sign_out_devices",
    label: "Also sign out paired phones and cancel pending enrollments",
    type: "checkbox",
    required: false,
  };
}
/** "Work profile"; a name that already ends in "profile" is kept as typed. */
function profileTitle(name) {
  return /profile$/i.test(name) ? name : name + " profile";
}
/** Shows a single-use invitation as a QR code with a copyable fallback, and
 * clears it from the page when the dialog closes or the invitation expires. */
async function showInvitation(invite, subject) {
  const waiting = formDialog(
    "Scan on this phone",
    subject +
      " · expires " +
      new Date(invite.expires * 1000).toLocaleTimeString() +
      ". The phone connects through its restricted WireGuard tunnel. It cannot access management. Then enter its displayed code in Approve.",
    [],
    async () => {},
    "Done",
  );
  const dialog = $("#dialog"),
    material = el("div", "invitation-material"),
    picture = el("img", "invite-qr"),
    status = el("p", "muted"),
    manual = el("details"),
    text = input("Invitation text", invite.code, "textarea");
  dialog.classList.add("invitation-dialog");
  picture.alt = "Private single-use enrollment invitation";
  // Avoid fractional-width modules, especially on small screens. The
  // encoder uses exactly eight source pixels per module including quiet zone.
  const sizeQr = () => {
    if (!picture.naturalWidth) return;
    const modules = picture.naturalWidth / 8;
    const pixels =
      Math.floor(
        Math.min(800, Math.max(300, innerHeight - 280), material.clientWidth) /
          modules,
      ) * modules;
    picture.style.width = pixels + "px";
    // Center with an integer offset too: a half-pixel origin blurs a
    // one-pixel module even when its width is an exact integer multiple.
    picture.style.marginLeft =
      Math.floor((material.clientWidth - pixels) / 2) + "px";
    picture.style.transform = "none";
    const bounds = picture.getBoundingClientRect();
    picture.style.transform = `translate(${Math.round(bounds.left) - bounds.left}px, ${Math.round(bounds.top) - bounds.top}px)`;
  };
  const resize = new ResizeObserver(sizeQr);
  resize.observe(material);
  picture.addEventListener("load", sizeQr, { once: true });
  text.node.readOnly = true;
  text.node.spellcheck = false;
  text.node.rows = 4;
  manual.append(el("summary", "", "Can’t scan? Paste the invitation instead"));
  addField(manual, text);
  const unavailable = () => {
    picture.remove();
    status.textContent =
      "The QR image could not be displayed. Copy the invitation below and paste it into Field Notes on the phone.";
    manual.open = true;
  };
  picture.addEventListener("error", unavailable, { once: true });
  if (invite.qr_png) picture.src = invite.qr_png;
  else unavailable();
  const copy = button(
    "Copy invitation",
    async () => {
      if (Date.now() >= invite.expires * 1000) return;
      try {
        await navigator.clipboard.writeText(invite.code);
        notice("Invitation copied. Treat it as a temporary secret.");
      } catch {
        manual.open = true;
        text.node.focus();
        text.node.select();
        notice(
          "Clipboard access was blocked. Copy the selected invitation text.",
        );
      }
    },
    "quiet",
  );
  material.append(status);
  if (invite.qr_png) material.append(picture);
  material.append(copy, manual);
  $("#dialog-body").append(material);
  const expiry = setTimeout(
    () => {
      picture.remove();
      copy.disabled = true;
      text.node.value = "";
      manual.remove();
      status.textContent = "";
      $("#dialog-body p").textContent =
        "This invitation has expired. Close this dialog and create a fresh one.";
    },
    Math.max(0, invite.expires * 1000 - Date.now()),
  );
  try {
    await waiting;
  } finally {
    clearTimeout(expiry);
    resize.disconnect();
    text.node.value = "";
    material.remove();
    dialog.classList.remove("invitation-dialog");
  }
}
function confirmedPassword(values) {
  if (values.new_password !== values.confirmation)
    throw Error("New passwords do not match.");
  return values.new_password;
}
async function changeOwnPassword() {
  if (state.drafts.size)
    await confirmDialog(
      "Change password with open drafts?",
      "Copy your text before continuing. Signing out clears drafts in this tab.",
      "Continue",
    );
  await formDialog(
    "Change your password",
    "This signs out your browsers. Paired phones keep working unless you select the option below. If the connection is lost, try the new password before retrying.",
    [
      {
        key: "current_password",
        label: "Current password",
        type: "password",
        max: 256,
        autocomplete: "current-password",
      },
      ...newPasswordFields(),
      deviceSignOutField(),
    ],
    (v) =>
      api("/account/password", {
        current_password: v.current_password,
        new_password: confirmedPassword(v),
        sign_out_devices: v.sign_out_devices,
      }),
    "Change password",
  );
  signedOut();
  notice("Password changed. Sign in with your new password.");
}
async function resetUserPassword(user) {
  await reauthenticate();
  await formDialog(
    "Reset password for " + user.name,
    "Share the replacement password securely. Their browsers are signed out. Paired phones keep working unless you select the option below. Use Revoke device to remove a phone's tunnel.",
    [...newPasswordFields(), deviceSignOutField()],
    (v) =>
      api("/admin", {
        action: "user.password",
        target: user.id,
        password: confirmedPassword(v),
        sign_out_devices: v.sign_out_devices,
      }),
    "Reset password",
  );
  await renderAdmin();
  notice(
    "Password reset for " +
      user.name +
      ". Their browsers have been signed out.",
  );
}

// Category definitions never own content. All destructive operations require
// an exact, revision-fenced review and do not delete assigned records.
async function categoryAdminAction(payload) {
  await api("/admin",payload);
  await refresh();
  await renderAdmin();
}
async function categoryForm(...arguments_) {
  // Authentication must precede opening the shared dialog. Opening the
  // password dialog from a form submission would reuse the same DOM dialog
  // and could lose the user's reviewed category mutation.
  await reauthenticate();
  return formDialog(...arguments_);
}
function renderCategoryAdmin() {
  const panel = el("section","panel");
  panel.append(el("h2","","Household categories"),
    el("p","muted","Categories describe work; they do not contain tasks. Renaming or archiving preserves record IDs, dates, notes, history and assignments. Manage custom categories here; built-in categories remain available."));
  const categories=state.snapshot?.categories || [];
  const allRecords=(state.snapshot?.records || []).filter(r=>["task","list","project","note","event"].includes(r.kind));
  const members=(c)=>allRecords.filter(r=>r.data.category==="custom:"+c.id);
  panel.append(button("New category",()=>categoryForm("New household category",
    "A new category becomes available to everyone after sync.",
    [{key:"name",label:"Category name",max:80}],
    v=>categoryAdminAction({action:"category.create",target:uuid(),name:v.name}),
    "Create category").catch(e=>{if(e?.name!=="DialogCanceled")notice(e.message)})));
  for(const c of categories) {
    const used=members(c),line=el("section","history-entry");
    line.append(el("h3","",c.name+(c.archived?" · archived":"")),
      el("p","muted",used.length+" directly assigned records. Archiving hides the category for new assignments but leaves existing records unchanged."));
    const buttons=el("div","history-actions");
    buttons.append(button("Rename",()=>categoryForm("Rename "+c.name,
      "Changes only the category label; original IDs and assignments are retained.",
      [{key:"name",label:"New name",value:c.name,max:80}],
      v=>categoryAdminAction({action:"category.rename",target:c.id,revision:c.revision,name:v.name}),
      "Rename category").catch(e=>{if(e?.name!=="DialogCanceled")notice(e.message)})));
    buttons.append(button(c.archived?"Unarchive":"Archive",async()=>{
      try{
        await reauthenticate();
        await categoryAdminAction({
          action:c.archived?"category.reopen":"category.archive",target:c.id,revision:c.revision,
        });
      }catch(e){if(e?.name!=="DialogCanceled")notice(e.message)}
    }));
    buttons.append(button("Merge / reassign",()=>categoryForm("Merge "+c.name,
      "Move only the "+used.length+" reviewed direct category assignments to a different category, preserving every record and its content. The old category is archived afterward. A concurrent change cancels the entire operation.",
      [{key:"into",label:"Destination category",options:allCategoryChoices().filter(([key])=>key!=="custom:"+c.id)},
       {key:"confirmation",label:"Type MERGE CATEGORY"}],
      async v=>{
        if(v.confirmation!=="MERGE CATEGORY")throw Error("Type MERGE CATEGORY");
        await categoryAdminAction({action:"category.merge",target:c.id,revision:c.revision,into:v.into,
          contents:used.map(r=>({id:r.id,revision:r.revision})),confirmation:v.confirmation});
      },"Merge categories").catch(e=>{if(e?.name!=="DialogCanceled")notice(e.message)})));
    const remove=button("Delete unused",()=>categoryForm("Delete unused category",
      "This deletes only the category definition; no tasks, lists, projects, notes or calendar events can be removed through this action.",
      [{key:"confirmation",label:"Type DELETE CATEGORY"}],
      async v=>{
        if(v.confirmation!=="DELETE CATEGORY")throw Error("Type DELETE CATEGORY");
        await categoryAdminAction({action:"category.delete",target:c.id,revision:c.revision,confirmation:v.confirmation});
      },"Delete category").catch(e=>{if(e?.name!=="DialogCanceled")notice(e.message)}),"danger");
    remove.disabled=used.length>0;
    buttons.append(remove);
    line.append(buttons);
    panel.append(line);
  }
  return panel;
}
async function renderAdmin() {
  const previousRoot = $(".admin-grid");
  if (!previousRoot) return;
  const data = await api("/admin");
  state.users = data.users;
  const directory = await api("/people");
  state.people = directory.people;
  state.directoryRevision = directory.revision;
  if (!previousRoot.isConnected) return;
  // Build off-screen, including async APK metadata, so polling never collapses
  // the visible management page while the response is being assembled.
  const root = el("div", "admin-grid");
  const clockPanel = el("section", "panel"),
    clockResult = el("p", "muted");
  clockPanel.append(
    el("h2", "", "Server time"),
    clockResult,
    button("Check time again", checkClock),
  );
  root.append(clockPanel);
  root.append(renderCategoryAdmin());
  async function checkClock() {
    try {
      const head = await api("/head");
      clockResult.textContent =
        (state.clockWarning || "Server and browser time agree.") +
        " Host: " +
        (head.clock_health?.source || "unavailable") +
        " · " +
        (head.clock_health?.status || "unknown") +
        ". Checks read the host's existing time service; Field Notes does not change it.";
    } catch (e) {
      clockResult.textContent = e.message;
    }
  }
  await checkClock();
  const people = el("section", "panel people-panel"),
    ph = el("div", "admin-title");
  ph.append(
    el("h2", "", "People"),
    button("+ Add person", async () => {
      await reauthenticate();
      await formDialog(
        "Add a household member",
        "Share the initial password securely. Roles are enforced by the server.",
        [
          { key: "name", label: "Name", max: 64 },
          {
            key: "password",
            label: "Initial password (12+ characters)",
            type: "password",
            min: 12,
            max: 256,
            autocomplete: "new-password",
          },
          {
            key: "confirmation",
            label: "Confirm initial password",
            type: "password",
            min: 12,
            max: 256,
            autocomplete: "new-password",
          },
          {
            key: "role",
            label: "Role",
            options:
              state.actor.role === "owner"
                ? [
                    ["member", "Member"],
                    ["viewer", "Viewer"],
                    ["admin", "Administrator"],
                    ["owner", "Owner"],
                  ]
                : [
                    ["member", "Member"],
                    ["viewer", "Viewer"],
                  ],
          },
        ],
        (v) => {
          if (v.password !== v.confirmation)
            throw Error("Initial passwords do not match.");
          return api("/admin", {
            action: "user.create",
            name: v.name,
            role: v.role,
            password: v.password,
          });
        },
        "Create user",
      );
      await renderAdmin();
    }),
  );
  people.append(ph);
  for (const u of data.users) {
    // Password, role and disable keep their own columns on every row, so the
    // same action lines up even when a row has fewer of them.
    const row = el("div", "item-row person-admin"),
      t = el("div"),
      slots = [el("span"), el("span"), el("span")];
    t.append(
      el("strong", "", u.name),
      el("div", "item-sub", roleLabel(u.role) + (u.active ? "" : " · disabled")),
    );
    row.append(t, ...slots);
    if (u.active) {
      if (u.id === state.actor.user_id)
        slots[0].replaceWith(button("Change password", changeOwnPassword));
      else if (
        state.actor.role === "owner" ||
        !["owner", "admin"].includes(u.role)
      )
        slots[0].replaceWith(button("Reset password", () => resetUserPassword(u)));
    }
    if (state.actor.role === "owner" && u.active) {
      slots[1].replaceWith(
        button("Change role", async () => {
          await reauthenticate();
          await formDialog(
            "Change role for " + u.name,
            "Changing a role revokes all of this person’s sessions.",
            [
              {
                key: "role",
                label: "New role",
                options: [
                  ["viewer", "Viewer"],
                  ["member", "Member"],
                  ["admin", "Administrator"],
                  ["owner", "Owner"],
                ],
                value: u.role,
              },
            ],
            (v) => api("/admin", { action: "user.role", target: u.id, ...v }),
            "Change role",
          );
          await renderAdmin();
        }),
      );
      if (u.id !== state.actor.user_id)
        slots[2].replaceWith(
          button(
            "Disable",
            async () => {
              await reauthenticate();
              await confirmDialog(
                "Disable " + u.name + "?",
                "All sessions will be revoked. Existing task content is retained.",
                "Disable user",
              );
              await api("/admin", { action: "user.disable", target: u.id });
              await renderAdmin();
            },
            "danger",
          ),
        );
    }
    people.append(row);
  }
  const devices = el("section", "panel wide"),
    dh = el("div", "admin-title");
  dh.append(
    el("h2", "", "Devices"),
    button(
      "Create invitation",
      async () => {
        await reauthenticate();
        let invite;
        await formDialog(
          "Enroll a phone",
          "Copy the public key shown on the phone’s enrollment screen and paste it here. Choose its account; the phone cannot choose its role. Management stays on your PC.",
          [
            {
              key: "user_id",
              label: "Account",
              options: data.users
                .filter(
                  (u) =>
                    u.active &&
                    (state.actor.role === "owner" ||
                      !["owner", "admin"].includes(u.role)),
                )
                .map((u) => [u.id, u.name + " · " + u.role]),
            },
            {
              key: "public_key",
              label: "Phone public key",
              min: 44,
              max: 44,
              autocomplete: "off",
            },
          ],
          async (v) => {
            invite = await api("/enrollment/tunnel-invitations", v);
          },
          "Create invitation",
        );
        await showInvitation(invite, invite.user + " · " + invite.role);
        await renderAdmin();
      },
      "primary",
    ),
  );
  devices.append(dh);
  const enroll = await api("/enrollment/devices");
  devices.append(
    el(
      "p",
      "muted",
      enroll.configured
        ? "Enrollment: phone public key → restricted peer → scan → confirm phone code → activate. The phone never connects to management. Each phone, and each Android profile added to it, has its own key and /32 address."
        : "Host networking is not configured. Run the Linux installer before enrolling phones.",
    ),
  );
  if (enroll.configured)
    devices.append(
      el(
        "p",
        "item-sub",
        "Host peer agent: " + (enroll.provisioner_status || "waiting"),
      ),
    );
  if (enroll.provisioner_error)
    devices.append(el("p", "error", enroll.provisioner_error));
  // Android profiles (companions) sit under their phone. Each keeps its own
  // key, address and session; the server records the link.
  const known = new Set(enroll.devices.map((d) => d.id)),
    profilesOf = (id) => enroll.devices.filter((d) => d.companion_of === id),
    ordered = [];
  for (const d of enroll.devices) {
    if (d.companion_of && known.has(d.companion_of)) continue;
    ordered.push(d, ...profilesOf(d.id));
  }
  for (const d of ordered) {
    const profile = Boolean(d.companion_of),
      phone = enroll.devices.find((p) => p.id === d.companion_of),
      live = profilesOf(d.id).filter(
        (p) => !["revoking", "revoked", "expired"].includes(p.state),
      ),
      row = el("div", profile ? "item-row device-profile" : "item-row"),
      label = el("div");
    label.append(
      el("strong", "", profile ? profileTitle(d.profile) : d.name),
      el(
        "div",
        "item-sub",
        (profile
          ? "On " + (phone ? phone.name : "a removed phone") + " · "
          : "") +
          d.user +
          " · " +
          d.state.replaceAll("_", " ") +
          (d.address ? " · " + d.address : "") +
          (live.length
            ? " · " +
              live.length +
              " other profile" +
              (live.length === 1 ? "" : "s")
            : ""),
      ),
    );
    row.append(label);
    if (d.can_manage && d.state === "pending_approval")
      row.append(
        button(
          "Approve",
          async () => {
            await reauthenticate();
            await formDialog(
              "Approve " + d.name,
              "Read the eight-character code directly from your phone. Its restricted tunnel is already provisioned. Approval grants task access after the host acknowledgement and activation checks.",
              [{ key: "verification", label: "Code shown on phone", max: 9 }],
              (v) => api("/enrollment/devices/" + d.id + "/approve", v),
              "Approve phone",
            );
            await renderAdmin();
          },
          "primary",
        ),
      );
    if (d.can_add_profile)
      row.append(
        button(
          "Add Android profile",
          async () => {
            await reauthenticate();
            let invite, name;
            await formDialog(
              "Add an Android profile to " + d.name,
              "Install Field Notes in the other profile on this phone, such as a work profile or a GrapheneOS secondary user, and paste the public key from its enrollment screen. The profile gets its own key, tunnel address and session on " +
                d.user +
                "’s account. Up to 8 profiles per phone. Revoking the phone later asks whether to revoke its profiles too.",
              [
                {
                  key: "profile",
                  label: "Profile name",
                  max: 40,
                  autocomplete: "off",
                },
                {
                  key: "public_key",
                  label: "Profile public key",
                  min: 44,
                  max: 44,
                  autocomplete: "off",
                },
              ],
              async (v) => {
                name = v.profile;
                invite = await api("/enrollment/tunnel-invitations", {
                  user_id: d.user_id,
                  public_key: v.public_key,
                  companion_of: d.id,
                  profile: v.profile,
                });
              },
              "Create invitation",
            );
            await showInvitation(
              invite,
              invite.user +
                " · " +
                invite.role +
                " · " +
                profileTitle(name) +
                " on " +
                d.name,
            );
            await renderAdmin();
          },
          "quiet",
        ),
      );
    if (d.can_manage && !["revoked", "expired"].includes(d.state))
      row.append(
        button(
          d.state === "revoking" ? "Removal pending" : "Revoke device",
          async () => {
            await reauthenticate();
            const path = "/enrollment/devices/" + d.id + "/revoke";
            if (live.length && d.state !== "revoking") {
              // No default: revoking profiles is right for a lost phone, wrong
              // when only the main profile's installation is being retired.
              await formDialog(
                "Revoke " + d.name + "?",
                "Content access stops immediately. Tunnel removal is only complete once the host acknowledges it. Other Android profiles still paired on this phone: " +
                  live.map((p) => p.profile).join(", ") +
                  ".",
                [
                  {
                    key: "include_companions",
                    label: "Other profiles on this phone",
                    options: [
                      ["", "Choose…"],
                      ["true", "Revoke them too (lost or retired phone)"],
                      ["false", "Keep them paired (remove only this profile)"],
                    ],
                  },
                ],
                (v) =>
                  api(path, {
                    include_companions: v.include_companions === "true",
                  }),
                "Revoke device",
              );
            } else {
              await confirmDialog(
                "Revoke " + (profile ? profileTitle(d.profile) : d.name) + "?",
                "Content access stops immediately. Tunnel removal is only complete once the host acknowledges it." +
                  (profile
                    ? " The phone and its other profiles keep working."
                    : ""),
                "Revoke device",
              );
              await api(path, {});
            }
            await renderAdmin();
          },
          "danger",
        ),
      );
    if (d.can_manage && d.can_purge)
      row.append(
        button(
          "Remove inactive pairing",
          async () => {
            await reauthenticate();
            await formDialog(
              "Remove inactive pairing for " + d.name,
              "This releases the old phone-key binding. Task data and the phone's local data stay in place. Reusing its key needs a fresh invitation; the old invitation and session cannot be reused.",
              [{ key: "confirmation", label: "Type REMOVE PAIRING" }],
              (v) => api("/enrollment/devices/" + d.id + "/purge", v),
              "Remove pairing",
            );
            await renderAdmin();
          },
          "quiet",
        ),
      );
    devices.append(row);
  }
  if (!enroll.devices.length)
    devices.append(
      el(
        "p",
        "muted",
        "No enrolled devices. First create an account, then its invitation.",
      ),
    );
  root.append(devices);
  await appendAndroidDownload(root, "panel wide");
  root.append(people);
  const sessions = el("section", "panel");
  sessions.append(el("h2", "", "Devices & sessions"));
  for (const s of data.sessions) {
    const row = el("div", "item-row"),
      t = el("div");
    t.append(
      el("strong", "", s.device || "Unnamed device"),
      el(
        "div",
        "item-sub",
        s.user +
          " · signed in " +
          new Date(s.created * 1000).toLocaleDateString(),
      ),
    );
    row.append(
      t,
      button(
        "Revoke",
        async () => {
          await reauthenticate();
          await api("/admin", { action: "session.revoke", target: s.id });
          await renderAdmin();
        },
        "danger",
      ),
    );
    sessions.append(row);
  }
  root.append(sessions);
  const recovery = el("section", "panel");
  recovery.append(
    el("h2", "", "Recovery & maintenance"),
    el(
      "p",
      "muted",
      "Backups are encrypted with your server recovery key. Keep a protected copy of that key separately.",
    ),
    button("Download encrypted backup", async () => {
      await reauthenticate();
      const r = await fetch("/api/admin/backup", {
        credentials: "same-origin",
      });
      if (!r.ok) throw Error((await r.json()).error);
      const u = URL.createObjectURL(await r.blob()),
        a = el("a");
      a.href = u;
      a.download = "field-notes.backup";
      a.click();
      setTimeout(() => URL.revokeObjectURL(u), 1000);
    }),
  );
  recovery.append(
    el(
      "p",
      "item-sub",
      "Restoration is a host-side operation: stop services, restore into a new directory, and reconnect clients. The web service cannot execute shell commands.",
    ),
  );
  if (state.actor.role === "owner")
    recovery.append(
      button(
        "Clear workspace…",
        async () => {
          await reauthenticate();
          await formDialog(
            "Clear the entire workspace",
            "This removes all projects, tasks, comments, and images from active data. Old offline changes will be rejected. Users and existing backups remain.",
            [{ key: "confirmation", label: "Type CLEAR WORKSPACE" }],
            async (v) => {
              await api("/admin", {
                action: "workspace.clear",
                generation: state.snapshot.generation,
                ...v,
              });
              state.drafts.clear();
              await refresh();
            },
            "Clear workspace",
          );
          render();
        },
        "danger",
      ),
    );
  root.append(recovery);
  const health = el("section", "panel");
  health.append(
    el("h2", "", "Server"),
    el("p", "", "Field Notes " + data.version),
    el(
      "div",
      "item-sub",
      "Workspace generation " + data.generation + " · event " + data.sequence,
    ),
    el(
      "p",
      "item-sub",
      "Admin interface: management LAN only. Phone transport: dedicated WireGuard device API. No Google push, analytics, or external page assets.",
    ),
  );
  root.append(health);
  FieldRecovery.management(root, data.recovery);
  const audit = el("section", "panel wide");
  audit.append(el("h2", "", "Administrative activity"));
  if (!data.audit.length)
    audit.append(el("p", "muted", "No administrative changes yet."));
  const person = (id) => data.users.find((u) => u.id === id)?.name;
  for (const item of data.audit) {
    const row = el("div", "item-row audit-row"),
      subject = person(item.target);
    row.append(
      el(
        "span",
        "",
        (AUDIT_LABELS[item.action] || item.action) +
          (subject && subject !== userName(item.actor) ? " · " + subject : ""),
      ),
      el(
        "span",
        "item-sub",
        userName(item.actor) +
          " · " +
          new Date(item.at * 1000).toLocaleString([], {
            month: "short",
            day: "numeric",
            year: "numeric",
            hour: "numeric",
            minute: "2-digit",
          }),
      ),
    );
    row.title = item.action;
    audit.append(row);
  }
  root.append(audit);
  if (previousRoot.isConnected)
    preserveViewport(() => previousRoot.replaceWith(root));
}
