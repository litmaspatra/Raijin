"""Offline Python helper utilities for Raijin (runs via Chaquopy when enabled)."""
import re

def extract_wikilinks(markdown_text: str) -> list:
    return list(dict.fromkeys(re.findall(r"\[\[([^\]]+)\]\]", markdown_text or "")))

def word_stats(text: str) -> dict:
    words = re.findall(r"\b\w+\b", text or "")
    return {"words": len(words), "chars": len(text or "")}
