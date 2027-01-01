//! Household stores: one list of shop names shared by every grocery and
//! shopping list. Items keep a plain name, so older apps, exports and history
//! still read them, but the server decides its spelling. A store's earlier names
//! stay as aliases, so a rename or merge never rewrites items, advances their
//! revisions or conflicts with edits queued on a phone.
//!
//! An item may be sold at several stores. `stores` then lists all of them and
//! `store` repeats the first, which is all an older app reads or writes.
use super::*;

const MAX_NAME: usize = 120;
const MAX_STORES: usize = 300;
const MAX_ALIASES: usize = 100;
const MAX_ITEM_STORES: usize = 20;

#[derive(Clone, Serialize, Deserialize)]
pub struct HouseholdStore {
    pub id: String,
    pub name: String,
    /// Other spellings that mean this store.
    pub aliases: Vec<String>,
    pub revision: i64,
}
#[derive(Serialize, Deserialize)]
struct Names {
    name: String,
    aliases: Vec<String>,
}

/// Case, spacing and punctuation never make a different store: "Trader Joe's",
/// "trader joes" and "TRADER  JOE’S" share one key.
fn key(name: &str) -> String {
    let letters: String = name
        .chars()
        .filter(|c| c.is_alphanumeric())
        .flat_map(char::to_lowercase)
        .collect();
    if letters.is_empty() {
        tidy(name).to_lowercase()
    } else {
        letters
    }
}
fn tidy(name: &str) -> String {
    name.split(|c: char| c.is_whitespace() || c.is_control())
        .filter(|part| !part.is_empty())
        .collect::<Vec<_>>()
        .join(" ")
}
fn find<'a>(stores: &'a [HouseholdStore], name: &str) -> Option<&'a HouseholdStore> {
    let wanted = key(name);
    stores.iter().find(|s| key(&s.name) == wanted).or_else(|| {
        stores
            .iter()
            .find(|s| s.aliases.iter().any(|a| key(a) == wanted))
    })
}

/// Every store named on an item, first one first.
pub(super) fn item_stores(data: &Value) -> Vec<String> {
    let all: Vec<String> = data["stores"]
        .as_array()
        .into_iter()
        .flatten()
        .filter_map(Value::as_str)
        .map(str::to_owned)
        .collect();
    let names = if all.is_empty() {
        vec![data["store"].as_str().unwrap_or("").to_owned()]
    } else {
        all
    };
    names.into_iter().filter(|n| !tidy(n).is_empty()).collect()
}
/// One store needs no list, so items that never had two keep their old form.
fn set_item_stores(data: &mut Value, names: Vec<String>) {
    if !names.is_empty() || data.get("store").is_some() {
        data["store"] = json!(names.first().cloned().unwrap_or_default());
    }
    if names.len() > 1 {
        data["stores"] = json!(names);
    } else if let Some(data) = data.as_object_mut() {
        data.remove("stores");
    }
}

impl Store {
    /// The first start with this version turns the names already typed on items
    /// into the store list. Items are not rewritten.
    pub(super) fn store_schema(&self) -> Result<()> {
        let tx = rusqlite::Transaction::new_unchecked(
            &self.db,
            rusqlite::TransactionBehavior::Immediate,
        )?;
        let exists: bool = self.db.query_row(
            "SELECT EXISTS(SELECT 1 FROM sqlite_master WHERE type='table' AND name='household_stores')",
            [],
            |r| r.get(0),
        )?;
        if !exists {
            self.db.execute_batch("CREATE TABLE household_stores(id TEXT PRIMARY KEY,revision INTEGER NOT NULL,data BLOB NOT NULL);")?;
            let mut spellings: BTreeMap<String, BTreeMap<String, usize>> = BTreeMap::new();
            for name in self.used_store_names()? {
                *spellings
                    .entry(key(&name))
                    .or_default()
                    .entry(name)
                    .or_default() += 1;
            }
            for (_, names) in spellings {
                // The most used spelling wins; a tie prefers one with capitals.
                let name = names
                    .iter()
                    .max_by_key(|(name, count)| (**count, name.chars().any(char::is_uppercase)))
                    .map(|(name, _)| name.clone())
                    .unwrap_or_default();
                self.put_store(&id(), 1, name, Vec::new())?;
            }
        }
        tx.commit()?;
        Ok(())
    }
    fn live_tasks(&self) -> Result<Vec<String>> {
        Ok(self
            .db
            .prepare("SELECT id FROM objects WHERE deleted=0 AND kind='task' ORDER BY rowid")?
            .query_map([], |r| r.get(0))?
            .collect::<std::result::Result<_, _>>()?)
    }
    fn used_store_names(&self) -> Result<Vec<String>> {
        let mut names = Vec::new();
        for id in self.live_tasks()? {
            names.extend(item_stores(&self.record(&id)?.data).iter().map(|n| tidy(n)));
        }
        Ok(names)
    }
    pub(super) fn stores(&self) -> Result<Vec<HouseholdStore>> {
        let rows = self
            .db
            .prepare("SELECT id,revision,data FROM household_stores ORDER BY id")?
            .query_map([], |r| {
                Ok((
                    r.get::<_, String>(0)?,
                    r.get::<_, i64>(1)?,
                    r.get::<_, Vec<u8>>(2)?,
                ))
            })?
            .collect::<std::result::Result<Vec<_>, _>>()?;
        rows.into_iter()
            .map(|(id, revision, data)| {
                let names: Names =
                    serde_json::from_slice(&self.vault.open(&format!("store:{id}"), &data)?)
                        .map_err(|_| Fault(500, "Store name was not valid".into()))?;
                Ok(HouseholdStore {
                    id,
                    name: names.name,
                    aliases: names.aliases,
                    revision,
                })
            })
            .collect()
    }
    fn put_store(
        &self,
        id: &str,
        revision: i64,
        name: String,
        aliases: Vec<String>,
    ) -> Result<HouseholdStore> {
        let raw = serde_json::to_vec(&Names {
            name: name.clone(),
            aliases: aliases.clone(),
        })
        .map_err(|_| Fault(500, "Serialization failed".into()))?;
        self.db.execute(
            "INSERT INTO household_stores(id,revision,data) VALUES(?,?,?) ON CONFLICT(id) DO UPDATE SET revision=excluded.revision,data=excluded.data",
            params![id, revision, self.vault.seal(&format!("store:{id}"), &raw)?],
        )?;
        Ok(HouseholdStore {
            id: id.into(),
            name,
            aliases,
            revision,
        })
    }
    fn store_name_input(data: &Value) -> Result<String> {
        let name = tidy(&text(data, "name", MAX_NAME)?);
        if name.is_empty() {
            return fail(400, "Enter a store name");
        }
        Ok(name)
    }
    /// Shows every item under its store's current name.
    pub(super) fn show_store(record: &mut Record, stores: &[HouseholdStore]) {
        if record.kind != "task" {
            return;
        }
        // Two names on one item can since have become the same store.
        let mut seen = std::collections::BTreeSet::new();
        let shown = item_stores(&record.data)
            .iter()
            .map(|name| find(stores, name).map_or_else(|| tidy(name), |s| s.name.clone()))
            .filter(|name| seen.insert(key(name)))
            .collect();
        set_item_stores(&mut record.data, shown);
    }
    /// The stores an edit asks for. An older app knows only `store`: the other
    /// stores it cannot show stay, unless it says the item has no store at all.
    pub(super) fn item_store_fields(&self, data: &Value, record: &mut Record) -> Result<()> {
        if let Some(value) = data.get("store") {
            let name = value
                .as_str()
                .ok_or(Fault(400, "store must be text".into()))?;
            if name.len() > MAX_NAME {
                return fail(400, "List field is too long");
            }
        }
        if let Some(value) = data.get("stores") {
            let names = value
                .as_array()
                .filter(|names| names.len() <= MAX_ITEM_STORES)
                .ok_or(Fault(
                    400,
                    format!("Choose up to {MAX_ITEM_STORES} stores for an item"),
                ))?
                .iter()
                .map(|name| {
                    name.as_str()
                        .filter(|n| n.len() <= MAX_NAME)
                        .map(str::to_owned)
                        .ok_or(Fault(400, "Store names must be short text".into()))
                })
                .collect::<Result<Vec<_>>>()?;
            record.data["store"] = json!("");
            set_item_stores(
                &mut record.data,
                names.into_iter().filter(|n| !tidy(n).is_empty()).collect(),
            );
        } else if let Some(name) = data["store"].as_str() {
            let known = self.stores()?;
            let same = |a: &str, b: &str| match (find(&known, a), find(&known, b)) {
                (Some(a), Some(b)) => a.id == b.id,
                _ => key(a) == key(b),
            };
            let mut names = Vec::new();
            if !tidy(name).is_empty() {
                names.push(name.to_owned());
                names.extend(
                    item_stores(&record.data)
                        .into_iter()
                        .skip(1)
                        .filter(|other| !same(other, name)),
                );
            }
            record.data["store"] = json!("");
            set_item_stores(&mut record.data, names);
        }
        Ok(())
    }
    /// The defined spelling for a name on an item. A name nobody defined yet,
    /// for example from an older app, an import or a restored version, joins the
    /// household list so it can be renamed or merged there.
    pub(super) fn adopt_store(&self, record: &mut Record) -> Result<()> {
        if record.kind != "task" {
            return Ok(());
        }
        for name in item_stores(&record.data) {
            let name = tidy(&name);
            let stores = self.stores()?;
            if find(&stores, &name).is_none() {
                self.new_store(&stores, &id(), name)?;
            }
        }
        Self::show_store(record, &self.stores()?);
        Ok(())
    }
    fn new_store(
        &self,
        stores: &[HouseholdStore],
        id: &str,
        name: String,
    ) -> Result<HouseholdStore> {
        if stores.len() >= MAX_STORES {
            return fail(
                413,
                "The store list is full; delete one before adding another",
            );
        }
        self.put_store(id, 1, name, Vec::new())
    }
    /// Stores are shared content: anyone who may edit lists may keep them tidy.
    /// The caller has checked the role, workspace fence and operation receipt.
    pub(super) fn store_command(&self, c: &Command) -> Result<Value> {
        let stores = self.stores()?;
        if c.action == "store.create" {
            fields(&c.data, &["name"])?;
            let name = Self::store_name_input(&c.data)?;
            // Two people adding the same store offline both succeed.
            if let Some(existing) = find(&stores, &name) {
                return Ok(json!(existing));
            }
            if stores.iter().any(|s| s.id == c.target) {
                return fail(409, "Store ID already exists; retry with a fresh ID");
            }
            return Ok(json!(self.new_store(&stores, &c.target, name)?));
        }
        let before = stores
            .iter()
            .find(|s| s.id == c.target)
            .ok_or(Fault(404, "This store is no longer in the list".into()))?;
        if c.expected_revision != Some(before.revision) {
            return fail(409, "This store changed. Review the list and try again");
        }
        match c.action.as_str() {
            "store.rename" => {
                fields(&c.data, &["name"])?;
                let name = Self::store_name_input(&c.data)?;
                if find(&stores, &name).is_some_and(|s| s.id != before.id) {
                    return fail(
                        409,
                        "Another store already has this name. Combine them instead",
                    );
                }
                let mut aliases = before.aliases.clone();
                aliases.push(before.name.clone());
                let aliases = Self::other_names(aliases, &name)?;
                Ok(json!(self.put_store(
                    &before.id,
                    before.revision + 1,
                    name,
                    aliases
                )?))
            }
            "store.merge" => {
                fields(&c.data, &["into"])?;
                let into = c.data["into"].as_str().unwrap_or("");
                if into == before.id {
                    return fail(400, "Choose a different store to combine with");
                }
                let into = stores.iter().find(|s| s.id == into).ok_or(Fault(
                    404,
                    "The other store is no longer in the list".into(),
                ))?;
                let mut aliases = into.aliases.clone();
                aliases.push(before.name.clone());
                aliases.extend(before.aliases.iter().cloned());
                let aliases = Self::other_names(aliases, &into.name)?;
                self.db
                    .execute("DELETE FROM household_stores WHERE id=?", [&before.id])?;
                Ok(json!(self.put_store(
                    &into.id,
                    into.revision + 1,
                    into.name.clone(),
                    aliases
                )?))
            }
            "store.delete" => {
                fields(&c.data, &[])?;
                // The items stay and simply lose this store. Their revisions do
                // too, so checking one off on an offline phone still applies.
                for id in self.live_tasks()? {
                    let mut item = self.record(&id)?;
                    let names = item_stores(&item.data);
                    let left: Vec<_> = names
                        .iter()
                        .filter(|n| find(&stores, n).is_none_or(|s| s.id != before.id))
                        .cloned()
                        .collect();
                    if left.len() < names.len() {
                        set_item_stores(&mut item.data, left);
                        self.save(&item, None)?;
                    }
                }
                self.db
                    .execute("DELETE FROM household_stores WHERE id=?", [&before.id])?;
                Ok(Value::Null)
            }
            _ => fail(400, "Unsupported command"),
        }
    }
    fn other_names(names: Vec<String>, current: &str) -> Result<Vec<String>> {
        let mut seen = std::collections::BTreeSet::from([key(current)]);
        let kept: Vec<_> = names.into_iter().filter(|n| seen.insert(key(n))).collect();
        if kept.len() > MAX_ALIASES {
            return fail(413, "This store already stands for too many other names");
        }
        Ok(kept)
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn case_spacing_and_punctuation_are_one_store() {
        for name in [
            "Trader Joe's",
            "trader joes",
            " TRADER  JOE’S ",
            "Trader-Joes",
        ] {
            assert_eq!(key(name), "traderjoes");
        }
        assert_ne!(key("Aldi"), key("Aldi 2"));
        assert_eq!(key("Čapek"), key("ČAPEK"));
        assert_eq!(key(" ★ "), "★");
        assert_eq!(tidy(" Whole\n Foods\t"), "Whole Foods");
    }
}
