//! Repo chores.
//!
//! ```text
//! cargo xtask i18n         generate platform string files from i18n/*.json
//! cargo xtask i18n-check   fail if generated files are stale or locales disagree
//! cargo xtask themes       validate themes/packs/*.json
//! ```
//!
//! ## i18n format
//! `i18n/<locale>.json` maps keys to either a string or a plural object
//! (`zero`/`one`/`two`/`few`/`many`/`other`; `other` required). `{name}`
//! is a placeholder. `zero` means exactly 0 in every language (it's not the
//! CLDR category). Placeholders named `count`, `done`, `goal` or `n` are
//! integers; the rest are strings. Arguments are positional in order of
//! first appearance in the `other` (or only) form; on Android and iOS pass
//! them in that order. `cargo xtask i18n` prints that order to
//! `i18n/ARGS.md` for reference.

use std::collections::BTreeMap;
use std::fmt::Write as _;
use std::path::{Path, PathBuf};

use anyhow::{Context, Result, bail};
use serde_json::{Map, Value};

const INT_ARGS: &[&str] = &["count", "done", "goal", "n"];
const PLURAL_CATS: &[&str] = &["zero", "one", "two", "few", "many", "other"];

fn root() -> PathBuf {
    Path::new(env!("CARGO_MANIFEST_DIR")).ancestors().nth(2).unwrap().to_path_buf()
}

fn main() -> Result<()> {
    let args: Vec<String> = std::env::args().skip(1).collect();
    match args.first().map(String::as_str) {
        Some("i18n") => i18n(false),
        Some("i18n-check") => i18n(true),
        Some("themes") => themes(),
        _ => {
            eprintln!("usage: cargo xtask <i18n|i18n-check|themes>");
            std::process::exit(2);
        }
    }
}

// i18n --------------------------------------------------------------------------------

#[derive(Debug, Clone)]
enum Msg {
    Plain(String),
    Plural(BTreeMap<String, String>),
}

impl Msg {
    fn primary(&self) -> &str {
        match self {
            Msg::Plain(s) => s,
            Msg::Plural(m) => &m["other"],
        }
    }
}

type Catalog = Vec<(String, Msg)>;

fn load(path: &Path) -> Result<(String, Catalog)> {
    let v: Map<String, Value> = serde_json::from_str(&std::fs::read_to_string(path)?).with_context(|| path.display().to_string())?;
    let locale = v.get("$locale").and_then(Value::as_str).context("missing $locale")?.to_owned();
    let mut out = Vec::new();
    for (k, val) in v {
        if k.starts_with('$') {
            continue;
        }
        if !k.chars().all(|c| c.is_ascii_lowercase() || c.is_ascii_digit() || c == '.' || c == '_') {
            bail!("{}: bad key {k}", path.display());
        }
        let msg = match val {
            Value::String(s) => Msg::Plain(s),
            Value::Object(o) => {
                let mut m = BTreeMap::new();
                for (cat, s) in o {
                    if !PLURAL_CATS.contains(&cat.as_str()) {
                        bail!("{k}: unknown plural category {cat}");
                    }
                    let text = s.as_str().with_context(|| format!("{k}.{cat} must be a string"))?.to_owned();
                    m.insert(cat, text);
                }
                if !m.contains_key("other") {
                    bail!("{k}: plurals need an 'other' form");
                }
                Msg::Plural(m)
            }
            _ => bail!("{k}: must be a string or plural object"),
        };
        out.push((k, msg));
    }
    Ok((locale, out))
}

/// Placeholder names in order of first appearance.
fn placeholders(s: &str) -> Vec<String> {
    let mut out: Vec<String> = Vec::new();
    let mut rest = s;
    while let Some(i) = rest.find('{') {
        rest = &rest[i + 1..];
        if let Some(j) = rest.find('}') {
            let name = &rest[..j];
            if !name.is_empty() && name.chars().all(|c| c.is_ascii_lowercase() || c == '_') && !out.iter().any(|n| n == name) {
                out.push(name.to_owned());
            }
            rest = &rest[j + 1..];
        }
    }
    out
}

fn args_of(m: &Msg) -> Vec<String> {
    let mut args = placeholders(m.primary());
    if let Msg::Plural(forms) = m {
        for f in forms.values() {
            for p in placeholders(f) {
                if !args.contains(&p) {
                    args.push(p);
                }
            }
        }
    }
    args
}

/// Replaces `{name}` with a positional printf spec.
fn to_printf(s: &str, args: &[String], string_spec: &str, int_spec: &str) -> String {
    let mut out = String::with_capacity(s.len());
    let mut rest = s;
    while let Some(i) = rest.find('{') {
        out.push_str(&rest[..i].replace('%', "%%"));
        let after = &rest[i + 1..];
        match after.find('}').map(|j| (&after[..j], j)) {
            Some((name, j)) if args.iter().any(|a| a == name) => {
                let pos = args.iter().position(|a| a == name).unwrap() + 1;
                let spec = if INT_ARGS.contains(&name) { int_spec } else { string_spec };
                write!(out, "%{pos}${spec}").unwrap();
                rest = &after[j + 1..];
            }
            _ => {
                out.push('{');
                rest = after;
            }
        }
    }
    out.push_str(&rest.replace('%', "%%"));
    out
}

fn android_escape(s: &str) -> String {
    let mut out = String::new();
    for (i, c) in s.chars().enumerate() {
        match c {
            '&' => out.push_str("&amp;"),
            '<' => out.push_str("&lt;"),
            '>' => out.push_str("&gt;"),
            '\'' => out.push_str("\\'"),
            '"' => out.push_str("\\\""),
            '\n' => out.push_str("\\n"),
            '@' | '?' if i == 0 => {
                out.push('\\');
                out.push(c);
            }
            c => out.push(c),
        }
    }
    out
}

fn android_name(key: &str) -> String {
    key.replace('.', "_")
}

fn android_xml(cat: &Catalog) -> String {
    let mut x = String::from("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n<!-- Generated by `cargo xtask i18n` from i18n/*.json. Do not edit. -->\n<resources>\n");
    for (k, m) in cat {
        let args = args_of(m);
        let name = android_name(k);
        match m {
            Msg::Plain(s) => {
                let formatted = if args.is_empty() { " formatted=\"false\"" } else { "" };
                let body = if args.is_empty() { s.clone() } else { to_printf(s, &args, "s", "d") };
                writeln!(x, "    <string name=\"{name}\"{formatted}>{}</string>", android_escape(&body)).unwrap();
            }
            Msg::Plural(forms) => {
                writeln!(x, "    <plurals name=\"{name}\">").unwrap();
                for (cat, s) in forms {
                    if cat == "zero" {
                        continue;
                    }
                    writeln!(x, "        <item quantity=\"{cat}\">{}</item>", android_escape(&to_printf(s, &args, "s", "d"))).unwrap();
                }
                writeln!(x, "    </plurals>").unwrap();
                if let Some(z) = forms.get("zero") {
                    writeln!(x, "    <string name=\"{name}_zero\">{}</string>", android_escape(&to_printf(z, &args, "s", "d"))).unwrap();
                }
            }
        }
    }
    x.push_str("</resources>\n");
    x
}

fn xcstrings(cats: &[(String, Catalog)]) -> String {
    let mut strings = Map::new();
    let keys: Vec<&String> = cats[0].1.iter().map(|(k, _)| k).collect();
    for k in keys {
        let mut locs = Map::new();
        for (locale, cat) in cats {
            let Some((_, m)) = cat.iter().find(|(kk, _)| kk == k) else { continue };
            let args = args_of(m);
            let unit = |s: &str| serde_json::json!({"stringUnit": {"state": "translated", "value": to_printf(s, &args, "@", "lld")}});
            let loc = match m {
                Msg::Plain(s) => unit(s),
                Msg::Plural(forms) => {
                    let mut p = Map::new();
                    for (c, s) in forms {
                        p.insert(c.clone(), unit(s));
                    }
                    serde_json::json!({"variations": {"plural": p}})
                }
            };
            locs.insert(locale.clone(), loc);
        }
        strings.insert(k.clone(), serde_json::json!({"extractionState": "manual", "localizations": locs}));
    }
    let doc = serde_json::json!({"sourceLanguage": "en", "strings": strings, "version": "1.0"});
    serde_json::to_string_pretty(&doc).unwrap() + "\n"
}

fn web_json(cat: &Catalog) -> String {
    let mut m = Map::new();
    for (k, msg) in cat {
        m.insert(
            k.clone(),
            match msg {
                Msg::Plain(s) => Value::String(s.clone()),
                Msg::Plural(f) => Value::Object(f.iter().map(|(c, s)| (c.clone(), Value::String(s.clone()))).collect()),
            },
        );
    }
    serde_json::to_string_pretty(&Value::Object(m)).unwrap() + "\n"
}

fn i18n(check: bool) -> Result<()> {
    let root = root();
    let mut cats = Vec::new();
    for e in std::fs::read_dir(root.join("i18n"))? {
        let p = e?.path();
        if p.extension().is_some_and(|x| x == "json") && p.file_name().is_some_and(|n| n != "schema.json") {
            cats.push(load(&p)?);
        }
    }
    cats.sort_by_key(|(l, _)| if l == "en" { String::new() } else { l.clone() });
    if cats.first().map(|c| c.0.as_str()) != Some("en") {
        bail!("i18n/en.json is the source locale and must exist");
    }

    // Every locale must have the same keys with the same placeholders.
    let mut problems = Vec::new();
    let (_, en) = &cats[0];
    for (locale, cat) in &cats[1..] {
        for (k, m) in en {
            match cat.iter().find(|(kk, _)| kk == k) {
                None => problems.push(format!("{locale}: missing {k}")),
                Some((_, t)) => {
                    let (mut a, mut b) = (args_of(m), args_of(t));
                    a.sort();
                    b.sort();
                    if a != b {
                        problems.push(format!("{locale}: {k} has placeholders {b:?}, expected {a:?}"));
                    }
                }
            }
        }
        for (k, _) in cat {
            if !en.iter().any(|(kk, _)| kk == k) {
                problems.push(format!("{locale}: extra key {k}"));
            }
        }
    }
    if !problems.is_empty() {
        bail!("i18n problems:\n  {}", problems.join("\n  "));
    }

    let mut files: Vec<(PathBuf, String)> = Vec::new();
    for (locale, cat) in &cats {
        let dir = if locale == "en" { "values".to_owned() } else { format!("values-{}", locale.replace('-', "-r")) };
        files.push((root.join(format!("android/app/src/main/res/{dir}/strings.xml")), android_xml(cat)));
        files.push((root.join(format!("web/src/lib/i18n/{locale}.json")), web_json(cat)));
    }
    files.push((root.join("ios/HiPuppy/Resources/Localizable.xcstrings"), xcstrings(&cats)));
    let mut args_md = String::from("# Message arguments\n\nGenerated by `cargo xtask i18n`. Pass arguments in this order on Android and iOS.\n\n| key | arguments |\n|---|---|\n");
    for (k, m) in en {
        let a = args_of(m);
        if !a.is_empty() {
            writeln!(args_md, "| `{k}` | {} |", a.iter().map(|x| format!("`{x}`")).collect::<Vec<_>>().join(", ")).unwrap();
        }
    }
    files.push((root.join("i18n/ARGS.md"), args_md));

    let mut stale = Vec::new();
    for (path, content) in files {
        if check {
            if std::fs::read_to_string(&path).ok().as_deref() != Some(content.as_str()) {
                stale.push(path.display().to_string());
            }
        } else {
            std::fs::create_dir_all(path.parent().unwrap())?;
            std::fs::write(&path, content)?;
        }
    }
    if !stale.is_empty() {
        bail!("generated i18n files are stale (run `cargo xtask i18n`):\n  {}", stale.join("\n  "));
    }
    println!("i18n: {} locale(s), {} keys{}", cats.len(), en.len(), if check { ", up to date" } else { "" });
    Ok(())
}

// Themes --------------------------------------------------------------------------------

const ROLES: &[&str] = &[
    "background", "on_background", "surface", "surface_dim", "surface_bright", "surface_container_lowest",
    "surface_container_low", "surface_container", "surface_container_high", "surface_container_highest", "on_surface",
    "on_surface_variant", "outline", "outline_variant", "inverse_surface", "inverse_on_surface", "inverse_primary",
    "primary", "on_primary", "primary_container", "on_primary_container", "secondary", "on_secondary",
    "secondary_container", "on_secondary_container", "tertiary", "on_tertiary", "tertiary_container",
    "on_tertiary_container", "error", "on_error", "error_container", "on_error_container", "success", "on_success",
    "warning", "on_warning", "points", "scrim", "shadow",
];

fn check_ref(r: &Value, palette: &Map<String, Value>, nested: bool) -> Result<()> {
    match r {
        Value::String(s) if s == "$accent" => Ok(()),
        Value::String(s) if s.starts_with('#') => {
            if s.len() == 7 && s[1..].chars().all(|c| c.is_ascii_hexdigit()) { Ok(()) } else { bail!("bad hex {s}") }
        }
        Value::String(s) => {
            if palette.contains_key(s) { Ok(()) } else { bail!("unknown palette name {s}") }
        }
        Value::Object(o) if !nested => {
            let m = o.get("mix").and_then(Value::as_array).context("expected {\"mix\": [a, b, t]}")?;
            if m.len() != 3 {
                bail!("mix takes [a, b, t]");
            }
            check_ref(&m[0], palette, true)?;
            check_ref(&m[1], palette, true)?;
            let t = m[2].as_f64().context("mix t must be a number")?;
            if !(0.0..=1.0).contains(&t) {
                bail!("mix t must be in [0, 1]");
            }
            Ok(())
        }
        _ => bail!("bad color reference {r}"),
    }
}

fn themes() -> Result<()> {
    let dir = root().join("themes/packs");
    let mut n = 0;
    for e in std::fs::read_dir(&dir)? {
        let p = e?.path();
        if p.extension().is_none_or(|x| x != "json") {
            continue;
        }
        let name = p.file_name().unwrap().to_string_lossy().to_string();
        let v: Map<String, Value> = serde_json::from_str(&std::fs::read_to_string(&p)?).with_context(|| name.clone())?;
        let ctx = |m: &str| format!("{name}: {m}");
        if v.get("format") != Some(&Value::from(1)) {
            bail!(ctx("format must be 1"));
        }
        let id = v.get("id").and_then(Value::as_str).with_context(|| ctx("missing id"))?;
        if format!("{id}.json") != name {
            bail!(ctx("file name must be <id>.json"));
        }
        let palette = v.get("palette").and_then(Value::as_object).with_context(|| ctx("missing palette"))?;
        for (k, c) in palette {
            check_ref(c, &Map::new(), true).with_context(|| ctx(&format!("palette.{k}")))?;
        }
        let accents = v.get("accents").and_then(Value::as_array).with_context(|| ctx("missing accents"))?;
        for a in accents {
            let a = a.as_str().with_context(|| ctx("accents are names"))?;
            if !palette.contains_key(a) {
                bail!(ctx(&format!("accent {a} isn't in the palette")));
            }
        }
        let def = v.get("default_accent").and_then(Value::as_str).with_context(|| ctx("missing default_accent"))?;
        if !accents.iter().any(|a| a == def) {
            bail!(ctx("default_accent must be one of accents"));
        }
        let roles = v.get("roles").and_then(Value::as_object).with_context(|| ctx("missing roles"))?;
        for r in ROLES {
            let val = roles.get(*r).with_context(|| ctx(&format!("missing role {r}")))?;
            check_ref(val, palette, false).with_context(|| ctx(&format!("roles.{r}")))?;
        }
        for k in roles.keys() {
            if !ROLES.contains(&k.as_str()) {
                bail!(ctx(&format!("unknown role {k}")));
            }
        }
        n += 1;
    }
    println!("themes: {n} pack(s) valid");
    Ok(())
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn printf_positions() {
        let args = vec!["count".to_string(), "points".to_string()];
        assert_eq!(to_printf("{count} {points} 100%", &args, "s", "d"), "%1$d %2$s 100%%");
        assert_eq!(to_printf("use {pet} here", &[], "s", "d"), "use {pet} here");
    }

    #[test]
    fn android_escapes() {
        assert_eq!(android_escape("don't <b>"), "don\\'t &lt;b&gt;");
        assert_eq!(android_escape("@name"), "\\@name");
    }
}
