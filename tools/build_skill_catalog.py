#!/usr/bin/env python3
"""Build site/api/skills.json, the compact Rustiverse skill catalog.

Reads the two public indexes of aicodedecode/awesome-muse-skills
(skills.json + skills-imported.json) and emits a small, minified catalog
the app/website can fetch without an app update:

    {"schema_version": 1,  # additive fields; old apps ignore them "generated_at": "<ISO-8601 UTC>", "count": N,
     "categories": [{"name": ..., "count": ...}, ...],
     "skills": [{"id", "name", "description", "category", "license",
                 "source_url", "skill_url", "verified", "curated",
                 "reviewed_level", "risk_labels", "category_clean",
                 "license_clear", "source_owner", "description_broken",
                 "variants_count", "is_variant"}, ...]}

Curation (catalog/curated.json) and the blocklist (catalog/blocklist.json)
are merged on every run, so the weekly upstream refresh keeps them.
reviewed_level records evidence honestly: reviewed / reviewed-with-risk
(SKILL.md read), conditional (companion references not yet audited),
legacy-verified (previously verified, not re-read), candidate (metadata
only, never shown as reviewed), community (not reviewed). Risk labels
mean "touches a sensitive area", not "dangerous".

Stdlib only. Fails loudly (non-zero exit, existing output untouched) when
a fetch fails or the upstream structure no longer matches expectations.
The output is written atomically, and `generated_at` is preserved when
the catalog content is unchanged, so scheduled runs only produce a diff
when the catalog actually changed.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import sys
import tempfile
import time
import urllib.error
import urllib.parse
import urllib.request
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path

REPO = "aicodedecode/awesome-muse-skills"
BRANCH = "main"
INDEX_URLS = [
    f"https://raw.githubusercontent.com/{REPO}/{BRANCH}/skills.json",
    f"https://raw.githubusercontent.com/{REPO}/{BRANCH}/skills-imported.json",
]
# Skills reviewed/installed by hand for Rustiverse; matched on slug id.
VERIFIED_IDS = {
    "impeccable",
    "frontend-design-direction",
    "ui-ux-designer",
    "android-native-dev",
    "rust-pro",
    "tauri-mobile-pro",
}
DESCRIPTION_MAX = 160
# 69 upstream categories -> 12 clean ones (audit 2026-12-22,
# peta-kategori.csv). Unknown categories fall back to "Lainnya".
CATEGORY_CLEAN = {
    "ai-agency": "Bisnis & Pemasaran", "ai-agents": "Data & AI",
    "ai-maestro": "Data & AI", "ai-ml": "Data & AI",
    "ai-research": "Data & AI", "analytics": "Data & AI",
    "api-development": "DevOps & Keamanan", "backend": "Pengembangan",
    "bdd-testing": "Pengujian", "business": "Bisnis & Pemasaran",
    "business-marketing": "Bisnis & Pemasaran",
    "business-tools": "Bisnis & Pemasaran", "career": "Bisnis & Pemasaran",
    "cloud-testing": "Pengujian", "community": "Bisnis & Pemasaran",
    "creative-design": "Desain", "crypto": "Crypto & Keuangan",
    "curviate": "Lainnya", "data": "Data & AI", "database": "Data & AI",
    "design": "Desain", "dev-tools": "Pengembangan",
    "development": "Pengembangan", "devops": "DevOps & Keamanan",
    "document-processing": "Produktivitas", "doordash": "Lainnya",
    "e2e-testing": "Pengujian",
    "engineering / code quality": "Pengembangan",
    "enterprise-communication": "Produktivitas", "everyday-assistant": "Produktivitas",
    "examples": "Produktivitas", "framework": "Pengembangan",
    "frontend": "Pengembangan", "game-development": "Game",
    "general": "Lainnya", "git": "Pengembangan",
    "granular-workflow-bundle": "Produktivitas", "marketing": "Bisnis & Pemasaran",
    "mcp": "Data & AI", "media": "Media & Video", "mobile": "Pengembangan",
    "mobile-testing": "Pengujian", "muse": "Data & AI",
    "open-banking-io": "Crypto & Keuangan", "operations": "DevOps & Keamanan",
    "packages": "DevOps & Keamanan", "performance": "DevOps & Keamanan",
    "pocketbase": "DevOps & Keamanan", "productivity": "Produktivitas",
    "railway": "DevOps & Keamanan", "saas-packs": "Bisnis & Pemasaran",
    "scientific": "Data & AI", "security": "DevOps & Keamanan",
    "sentry": "DevOps & Keamanan", "skill-enhancers": "Data & AI",
    "sports": "Lainnya", "tech": "Pengembangan",
    "test-automation": "Pengujian", "testing": "Pengujian",
    "unit-testing": "Pengujian", "utilities": "Produktivitas",
    "video": "Media & Video", "visual-testing": "Pengujian",
    "web-data": "Data & AI", "web-dev": "Pengembangan",
    "web-development": "Pengembangan", "workflow-automation": "Produktivitas",
    "workflow-bundle": "Produktivitas", "writing": "Menulis & Konten",
}
# Keyword reclassification for the meaningless "general" bucket.
GENERAL_KEYWORDS = [
    ("Media & Video", r"video|youtube|tiktok|reels|thumbnail|podcast|audio|music"),
    ("Desain", r"design|ui\b|ux\b|figma|logo|brand"),
    ("Pengembangan", r"code|coding|programming|developer|api\b|git\b|rust|python|javascript|typescript"),
    ("Bisnis & Pemasaran", r"marketing|sales|business|seo|ads\b|social media|content"),
    ("Data & AI", r"\bai\b|agent|data|machine learning|llm|prompt"),
    ("Menulis & Konten", r"writing|copywriting|blog|article|story"),
    ("Produktivitas", r"productivity|notes|calendar|task|workflow|automation"),
]
# Risk labels from metadata (name+description+category). A label means
# the skill touches a sensitive area, not that it is dangerous.
RISK_PATTERNS = {
    "terminal": r"terminal|shell|\bbash\b|\bzsh\b|powershell|command[- ]line|\bcli\b",
    "browser": r"browser|playwright|puppeteer|selenium|scrap|crawl",
    "filesystem": r"filesystem|file system|local files|file management",
    "credentials": r"password|credential|api key|\btoken\b|secret|vault|ssh key|oauth",
    "email-messages": r"gmail|\bemail\b|whatsapp|telegram|slack|discord|messaging",
    "crypto-wallet": r"crypto|wallet|bitcoin|ethereum|solana|web3|trading",
    "download-script": r"download|executable|binary|install script|run scripts?",
    "paid-api": r"paid api|api key|billing|subscription|credits|paid plan",
}
CLEAR_LICENSE_RE = re.compile(
    r"^(mit|mit-0|apache|bsd|isc|unlicense|cc-by|cc0|gpl|lgpl|mpl|epl|artistic)",
    re.IGNORECASE)
BROKEN_DESCRIPTION_RE = re.compile(r"^(>|>-|[|]|[|]-)?$")
LICENSE_MAX = 80
FETCH_TIMEOUT = 30
FETCH_ATTEMPTS = 3
MAX_INDEX_BYTES = 32 * 1024 * 1024
PATH_RE = re.compile(r"^skills(-imported)?/[A-Za-z0-9._-]+$")
NON_SLUG_RE = re.compile(r"[^a-z0-9]+")


class CatalogError(Exception):
    """Fatal problem; message is shown as-is and nothing is written."""


def fetch_index(url: str) -> list:
    last_error: Exception | None = None
    for attempt in range(1, FETCH_ATTEMPTS + 1):
        try:
            request = urllib.request.Request(
                url,
                headers={
                    "User-Agent": "rustiverse-skill-catalog/1",
                    "Accept": "application/json",
                },
            )
            with urllib.request.urlopen(request, timeout=FETCH_TIMEOUT) as resp:
                body = resp.read(MAX_INDEX_BYTES + 1)
            if len(body) > MAX_INDEX_BYTES:
                raise CatalogError(f"{url}: index exceeds {MAX_INDEX_BYTES} bytes")
            data = json.loads(body.decode("utf-8"))
            break
        except CatalogError:
            raise
        except (urllib.error.URLError, TimeoutError, UnicodeDecodeError,
                json.JSONDecodeError) as exc:
            last_error = exc
            if attempt < FETCH_ATTEMPTS:
                time.sleep(2 * attempt)
    else:
        raise CatalogError(f"failed to fetch {url}: {last_error}")
    if not isinstance(data, list) or not data:
        raise CatalogError(
            f"{url}: expected a non-empty JSON list, got {type(data).__name__}"
        )
    return data


def slugify(name: str) -> str:
    return NON_SLUG_RE.sub("-", name.lower()).strip("-")


def clean_text(value: object) -> str:
    return " ".join(value.split()) if isinstance(value, str) else ""


def truncate(text: str, limit: int) -> str:
    if len(text) <= limit:
        return text
    cut = text[: limit - 1].rsplit(" ", 1)[0].rstrip(" ,;:")
    return (cut or text[: limit - 1]) + "…"


def https_url(value: object) -> str | None:
    if not isinstance(value, str):
        return None
    url = value.strip()
    parts = urllib.parse.urlsplit(url)
    if parts.scheme == "https" and parts.netloc and not any(
        ch.isspace() for ch in url
    ):
        return url
    return None


def normalize(entry: object, index_url: str, position: int) -> dict:
    where = f"{index_url} entry #{position}"
    if not isinstance(entry, dict):
        raise CatalogError(f"{where}: expected an object, got {type(entry).__name__}")

    name = clean_text(entry.get("name"))
    if not name:
        raise CatalogError(f"{where}: missing/empty 'name'")
    skill_id = slugify(name)
    if not skill_id:
        raise CatalogError(f"{where}: name {name!r} produces an empty id")

    category = clean_text(entry.get("category")).lower()
    if not category:
        raise CatalogError(f"{where} ({name}): missing/empty 'category'")

    description = entry.get("description")
    if not isinstance(description, str):
        raise CatalogError(f"{where} ({name}): 'description' is not a string")

    path = entry.get("path")
    if not isinstance(path, str) or not PATH_RE.match(path):
        raise CatalogError(f"{where} ({name}): unexpected 'path' {path!r}")

    github_url = https_url(entry.get("github_url"))
    if github_url is None:
        raise CatalogError(f"{where} ({name}): 'github_url' is not an https URL")

    license_name = clean_text(entry.get("license"))
    # Imported entries carry the original source repo; fall back to the
    # skill's page in the index repo. Non-https values are dropped.
    source_url = https_url(entry.get("source_url")) or github_url

    return {
        "id": skill_id,
        "name": name,
        "description": truncate(clean_text(description), DESCRIPTION_MAX),
        "category": category,
        "license": truncate(license_name, LICENSE_MAX) if license_name else "Unknown",
        "source_url": source_url,
        "skill_url": (
            f"https://raw.githubusercontent.com/{REPO}/{BRANCH}/{path}/SKILL.md"
        ),
        "verified": skill_id in VERIFIED_IDS,
    }


CUSTOM_SKILLS_PATH = (
    Path(__file__).resolve().parent.parent / "catalog" / "custom-skills.json"
)
IMPORTED_SKILLS_PATH = (
    Path(__file__).resolve().parent.parent / "catalog" / "imported-skills.json"
)


def load_custom_skills(path: Path = CUSTOM_SKILLS_PATH) -> list[dict]:
    """Local catalog entries, merged on every regeneration.

    catalog/custom-skills.json holds the user's reviewed custom skills and
    catalog/imported-skills.json holds entries imported from repositories
    the user picked (community skills plus locally written tool wrappers).
    Both win on id collisions with the upstream index, custom entries win
    over imported ones, and the weekly upstream refresh never drops them.
    """
    if path == CUSTOM_SKILLS_PATH:
        imported = load_custom_skills(IMPORTED_SKILLS_PATH)
        custom = _load_entries(path)
        custom_ids = {skill["id"] for skill in custom}
        return [s for s in imported if s["id"] not in custom_ids] + custom
    return _load_entries(path)


def _load_entries(path: Path) -> list[dict]:
    if not path.exists():
        return []
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise CatalogError(f"cannot read custom skills {path}: {exc}") from exc
    entries = data.get("skills") if isinstance(data, dict) else None
    if not isinstance(entries, list):
        raise CatalogError(f"{path}: expected an object with a 'skills' list")
    skills = []
    for position, entry in enumerate(entries):
        where = f"{path} entry #{position}"
        if not isinstance(entry, dict):
            raise CatalogError(f"{where}: expected an object")
        skill_id = clean_text(entry.get("id"))
        name = clean_text(entry.get("name"))
        category = clean_text(entry.get("category")).lower()
        description = entry.get("description")
        source_url = https_url(entry.get("source_url"))
        skill_url = https_url(entry.get("skill_url"))
        if not skill_id or slugify(skill_id) != skill_id:
            raise CatalogError(f"{where}: invalid id {skill_id!r}")
        if not name or not category or not isinstance(description, str):
            raise CatalogError(f"{where} ({skill_id}): missing name/category/description")
        if source_url is None or skill_url is None:
            raise CatalogError(f"{where} ({skill_id}): URLs must be https")
        license_name = clean_text(entry.get("license"))
        skills.append({
            "id": skill_id,
            "name": name,
            "description": truncate(clean_text(description), DESCRIPTION_MAX),
            "category": category,
            "license": truncate(license_name, LICENSE_MAX) if license_name else "Unknown",
            "source_url": source_url,
            "skill_url": skill_url,
            "verified": entry.get("verified") is True,
        })
    return skills


CATALOG_DIR = Path(__file__).resolve().parent.parent / "catalog"
CURATED_PATH = CATALOG_DIR / "curated.json"
BLOCKLIST_PATH = CATALOG_DIR / "blocklist.json"
REVIEWED_LEVELS = {"reviewed", "reviewed-with-risk", "conditional",
                   "legacy-verified", "candidate"}


def load_curated(path: Path = CURATED_PATH) -> dict:
    """Rustiverse Picks curation: id -> {reviewed_level, risk_labels}."""
    if not path.exists():
        return {}
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise CatalogError(f"cannot read curated skills {path}: {exc}") from exc
    entries = data.get("skills") if isinstance(data, dict) else None
    if not isinstance(entries, list):
        raise CatalogError(f"{path}: expected an object with a 'skills' list")
    out = {}
    for entry in entries:
        if not isinstance(entry, dict):
            continue
        skill_id = clean_text(entry.get("id"))
        level = clean_text(entry.get("reviewed_level"))
        if skill_id and level in REVIEWED_LEVELS:
            labels = entry.get("risk_labels")
            out[skill_id] = {
                "reviewed_level": level,
                "risk_labels": [clean_text(x) for x in labels
                                if clean_text(x)] if isinstance(labels, list) else [],
            }
    return out


def load_blocklist(path: Path = BLOCKLIST_PATH) -> set:
    """Ids proven dangerous, each with a written reason in the file."""
    if not path.exists():
        return set()
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except (OSError, UnicodeDecodeError, json.JSONDecodeError) as exc:
        raise CatalogError(f"cannot read blocklist {path}: {exc}") from exc
    entries = data.get("blocked") if isinstance(data, dict) else None
    if not isinstance(entries, list):
        raise CatalogError(f"{path}: expected an object with a 'blocked' list")
    blocked = set()
    for entry in entries:
        if isinstance(entry, dict) and clean_text(entry.get("id")) \
                and clean_text(entry.get("reason")):
            blocked.add(clean_text(entry["id"]))
    return blocked


def category_clean(skill: dict) -> str:
    category = skill["category"]
    if category == "general":
        haystack = (skill["name"] + " " + skill["description"]).lower()
        for clean, pattern in GENERAL_KEYWORDS:
            if re.search(pattern, haystack):
                return clean
        return "Lainnya"
    return CATEGORY_CLEAN.get(category, "Lainnya")


def risk_labels(skill: dict, curated_labels: list) -> list:
    haystack = " ".join([skill["name"], skill["description"],
                         skill["category"], skill["id"]]).lower()
    labels = {label for label, pattern in RISK_PATTERNS.items()
              if re.search(pattern, haystack)}
    if skill["skill_url"].split("#")[0].lower().endswith(".zip"):
        labels.add("download-script")
    labels.update(curated_labels)
    return sorted(labels)


def source_owner(skill: dict) -> str:
    parts = urllib.parse.urlsplit(skill["source_url"])
    if parts.netloc == "github.com":
        segments = [x for x in parts.path.split("/") if x]
        return segments[0] if segments else "github.com"
    return parts.netloc


def enrich(skills: list[dict]) -> list[dict]:
    """Add curation, risk, clean-category and honesty fields in place."""
    curated = load_curated()
    blocked = load_blocklist()
    skills = [s for s in skills if s["id"] not in blocked]
    # Duplicate names across sources: mark the strongest entry primary
    # (curated/reviewed first, then clear license, then longest
    # description) and the rest as variants; nothing is deleted.
    by_name: dict[str, list[dict]] = {}
    for skill in skills:
        by_name.setdefault(skill["name"].lower(), []).append(skill)

    def strength(skill: dict) -> tuple:
        entry = curated.get(skill["id"], {})
        return (skill["id"] in curated,
                entry.get("reviewed_level") in
                ("reviewed", "reviewed-with-risk", "legacy-verified"),
                bool(CLEAR_LICENSE_RE.match(skill["license"])),
                len(skill["description"]))

    for skill in skills:
        entry = curated.get(skill["id"])
        skill["curated"] = entry is not None
        skill["reviewed_level"] = (
            entry["reviewed_level"] if entry else "community")
        # Back-compat boolean: only genuinely reviewed levels count;
        # candidates and conditional entries are not "verified".
        skill["verified"] = skill["reviewed_level"] in (
            "reviewed", "reviewed-with-risk", "legacy-verified")
        skill["risk_labels"] = risk_labels(
            skill, entry["risk_labels"] if entry else [])
        skill["category_clean"] = category_clean(skill)
        skill["license_clear"] = bool(
            CLEAR_LICENSE_RE.match(skill["license"]))
        skill["source_owner"] = source_owner(skill)
        broken = len(skill["description"]) <= 5 or bool(
            BROKEN_DESCRIPTION_RE.match(skill["description"]))
        skill["description_broken"] = broken
        if broken:
            # Never show ">" as a description; UI shows an honest
            # "no description / incomplete metadata" note instead.
            skill["description"] = ""
        group = by_name[skill["name"].lower()]
        skill["variants_count"] = len(group) - 1
        skill["is_variant"] = len(group) > 1 and skill is not max(
            group, key=strength)
    return skills



def build_catalog(indexes: list[tuple[str, list]]) -> dict:
    by_id: dict[str, dict] = {}
    # First index (skills.json, the curated set) wins on duplicate ids;
    # imported duplicates only fill ids not already present.
    for url, entries in indexes:
        for position, entry in enumerate(entries):
            skill = normalize(entry, url, position)
            by_id.setdefault(skill["id"], skill)
    # Custom user skills override upstream entries with the same id.
    for skill in load_custom_skills():
        by_id[skill["id"]] = skill

    missing = sorted(VERIFIED_IDS - by_id.keys())
    if missing:
        raise CatalogError(
            "verified skills missing from upstream index (renamed/removed?): "
            + ", ".join(missing)
        )

    skills = enrich([by_id[skill_id] for skill_id in sorted(by_id)])
    # Picks first in the file too, so simple consumers see curation first.
    skills.sort(key=lambda s: (not s["curated"], s["id"]))
    categories = [
        {"name": name, "count": count}
        for name, count in sorted(
            Counter(s["category_clean"] for s in skills).items(),
            key=lambda item: (-item[1], item[0]),
        )
    ]
    return {
        "schema_version": 1,  # additive; old apps ignore new fields
        "generated_at": datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "count": len(skills),
        "categories": categories,
        "skills": skills,
    }


def preserve_generated_at(catalog: dict, output: Path) -> None:
    """Keep the old timestamp if only the timestamp would change."""
    try:
        old = json.loads(output.read_text(encoding="utf-8"))
    except (OSError, UnicodeDecodeError, json.JSONDecodeError):
        return
    if not isinstance(old, dict) or not isinstance(old.get("generated_at"), str):
        return
    if all(old.get(key) == catalog[key]
           for key in ("schema_version", "count", "categories", "skills")):
        catalog["generated_at"] = old["generated_at"]


def write_atomic(catalog: dict, output: Path) -> int:
    payload = json.dumps(catalog, ensure_ascii=False, separators=(",", ":"))
    output.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(
        dir=output.parent, prefix=".skills-", suffix=".tmp"
    )
    try:
        with os.fdopen(fd, "w", encoding="utf-8", newline="\n") as tmp:
            tmp.write(payload)
            tmp.write("\n")
        os.chmod(tmp_name, 0o644)  # mkstemp creates 0o600
        os.replace(tmp_name, output)
    except BaseException:
        try:
            os.unlink(tmp_name)
        except OSError:
            pass
        raise
    return len(payload.encode("utf-8")) + 1


def main(argv: list[str] | None = None) -> int:
    repo_root = Path(__file__).resolve().parent.parent
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument(
        "--from-existing",
        type=Path,
        default=None,
        help="re-enrich an existing skills.json instead of fetching upstream",
    )
    parser.add_argument(
        "--output",
        type=Path,
        default=repo_root / "site" / "api" / "skills.json",
        help="output path (default: site/api/skills.json in this repo)",
    )
    args = parser.parse_args(argv)

    try:
        if args.from_existing:
            old = json.loads(args.from_existing.read_text(encoding="utf-8"))
            base = []
            for raw in old.get("skills", []):
                skill = {k: raw.get(k, "") for k in (
                    "id", "name", "description", "category", "license",
                    "source_url", "skill_url")}
                skill["verified"] = raw.get("verified") is True
                base.append(skill)
            # Local custom/imported entries win, as in a full build.
            by_id = {s["id"]: s for s in base}
            for skill in load_custom_skills():
                by_id[skill["id"]] = skill
            skills = enrich([by_id[k] for k in sorted(by_id)])
            skills.sort(key=lambda s: (not s["curated"], s["id"]))
            catalog = {
                "schema_version": 1,  # additive; old apps ignore new fields
                "generated_at": datetime.now(timezone.utc).strftime(
                    "%Y-%m-%dT%H:%M:%SZ"),
                "count": len(skills),
                "categories": [
                    {"name": name, "count": count}
                    for name, count in sorted(
                        Counter(s["category_clean"] for s in skills).items(),
                        key=lambda item: (-item[1], item[0]))],
                "skills": skills,
            }
        else:
            indexes = [(url, fetch_index(url)) for url in INDEX_URLS]
            catalog = build_catalog(indexes)
        preserve_generated_at(catalog, args.output)
        size = write_atomic(catalog, args.output)
    except CatalogError as exc:
        print(f"error: {exc}", file=sys.stderr)
        return 1
    except OSError as exc:
        print(f"error: cannot write {args.output}: {exc}", file=sys.stderr)
        return 1

    verified = sum(1 for s in catalog["skills"] if s["verified"])
    curated = sum(1 for s in catalog["skills"] if s["curated"])
    broken = sum(1 for s in catalog["skills"] if s["description_broken"])
    print(
        f"wrote {args.output}: {catalog['count']} skills, "
        f"{len(catalog['categories'])} clean categories, {verified} reviewed, "
        f"{curated} curated, {broken} broken descriptions hidden, "
        f"{size} bytes, generated_at={catalog['generated_at']}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
