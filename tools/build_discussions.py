#!/usr/bin/env python3
"""Build site/api/discussions.json from GitHub Discussions.

Mirrors the skill-catalog pattern: a scheduled GitHub Actions job runs
this with the workflow's built-in token, commits the JSON, and the
GitHub Pages deploy serves it. The apps only read the public JSON --
no token is ever embedded in the app, and there is no Rustiverse
server or account. Writing still happens on GitHub Discussions itself.

Usage:
    GH_TOKEN=... python3 tools/build_discussions.py
    python3 tools/build_discussions.py --from-file response.json  # tests

The output is intentionally small and public-only: thread title,
category, GitHub username, URL, comment count, timestamps, answered
state for Q&A, and a short plain-text excerpt. An empty community
(no discussions yet) produces a valid JSON with an empty list.
"""

import argparse
import json
import os
import sys
import urllib.request
from datetime import datetime, timezone
from pathlib import Path

REPO_OWNER = "whyudontteachme"
REPO_NAME = "rustiverse"
DISCUSSIONS_URL = f"https://github.com/{REPO_OWNER}/{REPO_NAME}/discussions"
OUTPUT = Path(__file__).resolve().parent.parent / "site" / "api" / "discussions.json"
MAX_DISCUSSIONS = 50
EXCERPT_CHARS = 180

QUERY = """
query($owner: String!, $name: String!, $count: Int!) {
  repository(owner: $owner, name: $name) {
    discussionCategories(first: 20) {
      nodes { name slug description isAnswerable }
    }
    discussions(first: $count, orderBy: {field: UPDATED_AT, direction: DESC}) {
      nodes {
        title
        url
        bodyText
        createdAt
        updatedAt
        author { login }
        category { name slug }
        comments { totalCount }
        answer { id }
      }
    }
  }
}
"""


def clean_text(value, limit):
    text = " ".join(str(value or "").split())
    return text[:limit].rstrip()


def valid_discussion_url(url):
    return isinstance(url, str) and url.startswith(DISCUSSIONS_URL + "/")


def transform(payload, generated_at=None):
    """GraphQL payload -> public discussions.json dict. Pure; testable."""
    repo = (payload.get("data") or {}).get("repository") or {}

    categories = []
    for node in (repo.get("discussionCategories") or {}).get("nodes") or []:
        if not isinstance(node, dict):
            continue
        name = clean_text(node.get("name"), 60)
        slug = clean_text(node.get("slug"), 60)
        if not name or not slug:
            continue
        categories.append({
            "name": name,
            "slug": slug,
            "description": clean_text(node.get("description"), 200),
            "is_answerable": bool(node.get("isAnswerable")),
        })

    discussions = []
    counts = {}
    for node in (repo.get("discussions") or {}).get("nodes") or []:
        if not isinstance(node, dict):
            continue
        title = clean_text(node.get("title"), 200)
        url = node.get("url")
        if not title or not valid_discussion_url(url):
            continue
        category = node.get("category") or {}
        slug = clean_text(category.get("slug"), 60)
        counts[slug] = counts.get(slug, 0) + 1
        discussions.append({
            "title": title,
            "url": url,
            "excerpt": clean_text(node.get("bodyText"), EXCERPT_CHARS),
            "author": clean_text((node.get("author") or {}).get("login"), 60),
            "category": clean_text(category.get("name"), 60),
            "category_slug": slug,
            "comments": int((node.get("comments") or {}).get("totalCount") or 0),
            "created_at": clean_text(node.get("createdAt"), 40),
            "updated_at": clean_text(node.get("updatedAt"), 40),
            "answered": bool(node.get("answer")),
        })

    for category in categories:
        category["count"] = counts.get(category["slug"], 0)

    return {
        "generated_at": generated_at or datetime.now(timezone.utc)
        .strftime("%Y-%m-%dT%H:%M:%SZ"),
        "repository": f"{REPO_OWNER}/{REPO_NAME}",
        "discussions_url": DISCUSSIONS_URL,
        "count": len(discussions),
        "categories": categories,
        "discussions": discussions,
    }


def fetch_payload(token):
    body = json.dumps({
        "query": QUERY,
        "variables": {
            "owner": REPO_OWNER,
            "name": REPO_NAME,
            "count": MAX_DISCUSSIONS,
        },
    }).encode("utf-8")
    request = urllib.request.Request(
        "https://api.github.com/graphql",
        data=body,
        headers={
            "Authorization": f"Bearer {token}",
            "Content-Type": "application/json",
            "User-Agent": "rustiverse-discussions-json",
        },
    )
    with urllib.request.urlopen(request, timeout=30) as response:
        payload = json.loads(response.read().decode("utf-8"))
    if payload.get("errors"):
        raise SystemExit(f"GitHub GraphQL errors: {payload['errors']}")
    return payload


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", default=str(OUTPUT))
    parser.add_argument(
        "--from-file",
        help="Read a saved GraphQL response instead of calling the API (tests).",
    )
    args = parser.parse_args()

    if args.from_file:
        payload = json.loads(Path(args.from_file).read_text(encoding="utf-8"))
    else:
        token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
        if not token:
            raise SystemExit(
                "GH_TOKEN/GITHUB_TOKEN is not set; the workflow provides "
                "the built-in token. Refusing to call the API unauthenticated."
            )
        payload = fetch_payload(token)

    data = transform(payload)
    output = Path(args.output)
    # Keep the old timestamp when nothing else changed, so the
    # scheduled workflow does not commit every 6 hours for nothing.
    try:
        previous = json.loads(output.read_text(encoding="utf-8"))
        if (previous.get("discussions") == data["discussions"]
                and previous.get("categories") == data["categories"]
                and previous.get("generated_at")):
            data["generated_at"] = previous["generated_at"]
    except (OSError, ValueError):
        pass
    output.parent.mkdir(parents=True, exist_ok=True)
    output.write_text(
        json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
    )
    print(f"Wrote {output} ({data['count']} discussions, "
          f"{len(data['categories'])} categories)")


if __name__ == "__main__":
    sys.exit(main())
