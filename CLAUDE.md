# Context above 70%: hand over to Notion, then compact (always applies)

- The user's standing rule for every session: when context use passes 70%, move what matters to Notion, then compact. At the next safe point write (or update) this session's page under the Notion page 「Claude Code｜引き継ぎログ」 (find it by title; what to write and what never to write is on that page), titled `YYYY-MM-DD <repo> <topic>`. No secrets.
- `.claude/hooks/context-handover.py` announces the 70% point; auto-compaction runs at 75% (`CLAUDE_AUTOCOMPACT_PCT_OVERRIDE` in `.claude/settings.json`). After a compaction read the handover page before going on.
