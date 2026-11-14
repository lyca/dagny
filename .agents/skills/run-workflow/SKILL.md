---
name: run-workflow
description: 'How to write and run a dynamic workflow script with the `run_workflow` tool: a Python script that orchestrates many agents with `agent`, `parallel`, `pipeline`, and `phase`. Use when a task splits into many independent or staged pieces of agent work (fan out over files, modules, bugs, or review angles, then aggregate), or when the user asks for a workflow. Don''t use for a single delegated task (use a subagent) or for legacy workflow files (see migrate-workflows).'
metadata:
    namespace: system
---
# Dynamic workflows with `run_workflow`

Pass Python 3.8+ code via `Script` or `ScriptPath` (file is easier to iterate on), plus a one-line `Description`. Set `WaitMsBeforeAsync` (<=10000) only for fast `call_tool` fan-outs. `Args` (JSON object) is exposed as `args` (validated against `workflow.json` for saved workflows).

## Runtime Rules
- Top-level `await` and `async def` helpers work. Installed library workflows are importable; local modules are not.
- Globals: `CONVERSATION_ID`, `STEP_INDEX`, `WORKSPACES` (tuple, primary first). `Cwd` defaults to `WORKSPACES[0]`.
- `log(*args)` writes to `Logs:` and UI; `print()`, stderr, child-process output, and trailing expression `repr` go to `Output:`. Uncaught exceptions abort and report the line number.

## Primitives
- `phase(name)` — groups subsequent logs and agent cards under `name`.
- `agent(prompt=None, schema=None, role=None, type_name="self", workspace="inherit", model=None)`:
  - `schema` (required): JSON schema dict/str (e.g. `{"type": "string"}`). Agent returns via `finish`; exiting without `finish` fails the workflow.
  - `workspace`: `"inherit"`, `"branch"` (isolated clone for parallel edits), or `"share"` (shared repo).
  - `model`: `"inherit"`, `"flash_lite"`, `"flash"`, or `"pro"`.
  - **Single-use**: `await agent(prompt, schema)` runs once lazily (re-awaiting returns cached result). Unawaited agents never run.
  - **Multi-turn**: `a = agent(standing_prompt, role=...)`, then `await a(turn_prompt, schema)` sequentially (`schema` defaults to agent's; failed turn raises but `a` stays usable; `del a` ends it early). Never both await and call `a`.
  - Agents cannot see the script or each other—put all required context in each prompt. Set `role` (or concise first line) for the UI card title.
- `parallel(items, fn)` / `pipeline(items, fn)` — `fn(item)` must return an awaitable (`agent(...)`, `a(...)`, nested `parallel`/`pipeline`, or `async def`). `parallel` cancels siblings on first failure.
- `await call_tool(name, **args)` — calls allowed tools directly and returns `str`. Raises `ToolError(.tool, .message, .denied)` (`denied=True` if blocked by hook/permission; no user prompts possible). Outputs aren't returned unless logged/printed.
- `await trajectory(last=None, types=None, tools=None, min_index=None, max_index=None)` — returns pre-workflow `Step` dicts with attribute access (`index`, `type` e.g. `"USER_INPUT"|"PLANNER_RESPONSE"|"SYSTEM_MESSAGE"|"GENERIC"`, `status` `"DONE"|"ERROR"|"CLEARED"`, `text`, `tool`, `args`, `output` capped at 200k). Read `transcript.jsonl`/`transcript_full.jsonl` for cleared or post-start steps.
