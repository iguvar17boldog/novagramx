#!/usr/bin/env python3
"""Validate a mobile capture and stage it for human review; never edit the registry."""
import argparse
import json
import pathlib
import re

TOPICS = {"capital_finance", "ai_technology", "energy_industry", "macro_fiscal",
          "labour_demography", "institutions_geopolitics"}

def read(path):
    if path.stat().st_size > 10485760:
        raise ValueError("Input exceeds 10 MiB")
    return json.loads(path.read_text(encoding="utf-8"))

def integer(value, lo, hi):
    return type(value) is int and lo <= value <= hi

def bounded(value, limit):
    return isinstance(value, str) and 0 < len(value) <= limit

def stage(capture, registry=None):
    if not isinstance(capture, dict) or capture.get("schema") != "kvarta.research.capture.v2":
        raise ValueError("Unsupported capture schema")
    if capture.get("scope") != "current_filtered_preview" or capture.get("complete") is not False:
        raise ValueError("Unexpected scope")
    generated = capture.get("generated_at_unix")
    if not integer(generated, 1, 4102444800):
        raise ValueError("Invalid generation time")
    rows = capture.get("signals")
    if not isinstance(rows, list) or not 1 <= len(rows) <= 50:
        raise ValueError("Expected 1–50 signals")
    known = set()
    if registry is not None:
        if not isinstance(registry, dict) or not isinstance(registry.get("entries"), list):
            raise ValueError("Registry entries unavailable")
        for entry in registry["entries"]:
            if not isinstance(entry, dict):
                raise ValueError("Malformed registry entry")
            for val in (entry.get("id"), entry.get("canonical_id")):
                if isinstance(val, str): known.add(val)
            aliases = entry.get("aliases", [])
            if not isinstance(aliases, list): raise ValueError("Malformed registry aliases")
            known.update(a for a in aliases if isinstance(a, str))
    accepted, existing, duplicates, seen = [], [], [], {}
    for row in rows:
        if not isinstance(row, dict): raise ValueError("Malformed signal")
        ch = row.get("channel_id")
        msg = row.get("message_id")
        if not isinstance(ch, str) or not re.fullmatch(r"[1-9][0-9]{0,18}", ch) or not integer(msg, 1, 2147483647):
            raise ValueError("Invalid source ID")
        if row.get("source_type") != "telegram_channel_excerpt" or row.get("verification") != "unverified_source_excerpt":
            raise ValueError("Unrecognised source or verification")
        if not integer(row.get("published_at_unix"), 1, generated + 86400):
            raise ValueError("Invalid source time")
        if not bounded(row.get("channel_title"), 200) or not bounded(row.get("excerpt"), 500) or type(row.get("watch_match")) is not bool:
            raise ValueError("Invalid source excerpt")
        hints = row.get("topic_hints")
        if not isinstance(hints, dict) or not set(hints) <= TOPICS:
            raise ValueError("Unknown topic hints")
        for terms in hints.values():
            if not isinstance(terms, list) or not 1 <= len(terms) <= 30 or any(not bounded(t, 100) for t in terms):
                raise ValueError("Invalid topic terms")
        alias = f"telegram:{ch}:{msg}"
        clean = {k: row[k] for k in ("source_type", "channel_id", "message_id", "published_at_unix", "channel_title", "excerpt", "watch_match", "verification", "topic_hints")}
        if alias in seen:
            if clean != seen[alias]: raise ValueError("Conflicting duplicate: " + alias)
            duplicates.append(alias)
            continue
        seen[alias] = clean
        if alias in known:
            existing.append(alias)
            continue
        accepted.append({"source_alias": alias, "evidence_status": "unverified", "review_status":"pending",
                         "validation_pending": ["verify_original_source", "check_context", "deduplicate_against_corpus", "approve_model_mapping"],
                         "capture": clean})
    return {"schema": "kvarta.research.mobile.review.v1", "capture_generated_at_unix": generated,
            "registry_compared": registry is not None, "registry_modified": False, "entries": accepted,
            "existing_aliases": existing, "duplicate_aliases": duplicates}

def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("capture", type=pathlib.Path)
    ap.add_argument("--registry", type=pathlib.Path)
    ap.add_argument("--output", type=pathlib.Path, required=True)
    a = ap.parse_args()
    result = stage(read(a.capture), read(a.registry) if a.registry else None)
    # Exclusive creation also prevents writes to the source or canonical registry.
    with a.output.open("x", encoding="utf-8") as f:
        json.dump(result, f, ensure_ascii=False, indent=2)
        f.write("\n")
    print("Pending review:", len(result["entries"]), "existing aliases:", len(result["existing_aliases"]))

if __name__ == "__main__":
    main()
