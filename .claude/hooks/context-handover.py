#!/usr/bin/env python3
"""Context use above 70%: tell Claude to write a handover page in Notion before compaction.

UserPromptSubmit / PostToolUse: adds the instruction once per stretch between two compactions.
SessionStart (compact): starts a new stretch and tells Claude to go on from the handover page.
Auto-compaction itself starts at CLAUDE_AUTOCOMPACT_PCT_OVERRIDE % (.claude/settings.json "env").
Never blocks anything: every problem ends in exit 0 without output.
"""
import json
import os
import re
import sys
import tempfile

LIMIT = 70
# Tokens that count as 100%: Claude Code compacts relative to this window, not to the model's maximum.
WINDOW = 400_000
SMALL_WINDOW = 200_000  # haiku
TAIL_BYTES = 4_000_000


def used_tokens(path):
    """(tokens, model) of the last main-session request, or None after a compaction with no request yet."""
    with open(path, "rb") as f:
        f.seek(0, os.SEEK_END)
        f.seek(max(0, f.tell() - TAIL_BYTES))
        lines = f.read().splitlines()
    for line in reversed(lines):
        try:
            entry = json.loads(line)
        except ValueError:
            continue
        if not isinstance(entry, dict) or entry.get("isSidechain"):
            continue
        if entry.get("type") == "system" and entry.get("subtype") == "compact_boundary":
            return None
        message = entry.get("message")
        usage = message.get("usage") if entry.get("type") == "assistant" and isinstance(message, dict) else None
        if usage:
            keys = ("input_tokens", "cache_read_input_tokens", "cache_creation_input_tokens", "output_tokens")
            return sum(usage.get(k) or 0 for k in keys), str(message.get("model", ""))
    return None


def main():
    data = json.load(sys.stdin)
    if data.get("agent_id"):  # subagents have their own context
        return
    event = data.get("hook_event_name", "")
    session = re.sub(r"[^\w-]", "", str(data.get("session_id", "")))
    marker = os.path.join(tempfile.gettempdir(), f"claude-handover-{session}")
    if event == "SessionStart":
        if os.path.exists(marker):
            os.remove(marker)
        text = (
            "The conversation was just compacted. If a handover page for this session exists in Notion "
            "(「Claude Code｜引き継ぎログ」, search by title), read it before going on. If none was written, "
            "write one now from the summary."
        )
    else:
        if os.path.exists(marker):
            return
        found = used_tokens(data["transcript_path"])
        if not found:
            return
        tokens, model = found
        window = SMALL_WINDOW if "haiku" in model else WINDOW
        percent = tokens * 100 // window
        if percent < LIMIT:
            return
        open(marker, "w").close()
        text = (
            f"Context use is {percent}% (limit {LIMIT}%). The user's standing rule: at the next safe point, and before "
            "starting anything big, write or update this session's handover page in Notion under "
            "「Claude Code｜引き継ぎログ」 (find it by title; what to write is on that page), then go on. Compaction then runs by itself."
        )
    print(json.dumps({"hookSpecificOutput": {"hookEventName": event, "additionalContext": text}}, ensure_ascii=False))


try:
    main()
except Exception:
    pass
