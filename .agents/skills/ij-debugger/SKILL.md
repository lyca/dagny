---
name: ij-debugger
description: "Debugger-first runtime root-cause analysis for JVM code in IntelliJ IDEA. Use when runtime state or control-flow evidence is needed (values, branches, call order, reachability), when the question spans long call chains across many files, or when the user explicitly requests the debugger. Evidence comes from logpoints/breakpoints, stepping, stacks, runtime values, expression evaluation, and control-flow observations."
allowed-tools: execute_tool
---

# IntelliJ IDEA Debugger Skill

Invoke all debugger and run-config tools via `execute_tool(command="<tool> --param value ...")` (never call underlying handles directly). Use `<tool> --help` to check exact params.

## Router Argument Rules
- Every `--param` needs a value (`true`/`false` for booleans). Omit optional params completely—never pass `""`, `"/"`, `"."`, or `"__omit__"`.
- **Quote values with spaces/operators**: wrap expressions in `'...'` (`--logExpression 'a.getCount() + 1'`), or `"..."` if the expression contains `'` (`--logExpression "name == 'tax'"`). Never backslash-escape quotes or JSON-encode.

## Logpoint-First Workflow
Default to **non-suspending logpoints** before suspending threads or editing source (never add temporary `print`/logs to source). Escalate only when needed:
1. **Logpoint**: `xdebug_set_breakpoint --filePath <p> --line <n> --logExpression '<expr>' --suspendPolicy NONE` (add `--condition '<expr>'` / `--isLogStack true` to filter or log call paths).
2. **Thread/stack (running)**: `xdebug_control_session --action PAUSE` → `xdebug_get_threads` / `xdebug_get_stack`.
3. **Suspending breakpoint**: `xdebug_set_breakpoint --filePath <p> --line <n>` (no `--logExpression`, default `--suspendPolicy ALL`), then `--action WAIT_FOR_PAUSE` + `xdebug_get_stack` / `xdebug_get_frame_values`.
4. **Evaluate / Mutate (paused only)**: `xdebug_evaluate_expression` / `xdebug_set_variable` (mutation requires explicit justification).

Always collect concrete runtime evidence (logpoint hits, `frameValues`, or `stack`) before asserting root cause or editing code. For tests, default to `AUTO` execution (`xdebug_start_debugger_session`); only ask the user to reproduce when `ASSISTED`/UI-only.

## Logpoint Placement, Expressions & Events
- **Scope**: `--logExpression` evaluates *before* the line runs. Place logpoints on the first executable line *after* all referenced variables are assigned (after multi-line chains; first body line, not method signature).
- **Side-effect-free**: keep `--logExpression` and `--condition` pure reads (use FQN for static/global symbols).
- **Events (JVM)**: output is buffered, not printed to console. Drain via `execute_tool(command="xdebug_control_session --action DRAIN_EVENTS")` and inspect both `tracepointOutputsTail` (maps `message` to `breakpointId`/`filePath`/`line`) and `breakpointErrorsTail`. Draining consumes events—drain periodically on high-volume runs.

## Session & Breakpoint Hygiene
- Start with `xdebug_get_debugger_status` (reuse active relevant `sessionId`; refresh if stopped/missing) and `xdebug_list_breakpoints` (preserve `user`-owned breakpoints).
- Resolve `--configurationName` only from `get_run_configurations` (check `supportsDynamicLaunchOverrides` before passing `--programArguments`/`--workingDirectory`/`--envs`).
- `xdebug_set_breakpoint` modes are mutually exclusive: **Location** (`--filePath` + `--line`) OR **`breakpointId`** (`--breakpointId <id>`). **`breakpointId` mode rewrites the whole breakpoint**—re-pass its full state from `xdebug_list_breakpoints` or omitted fields reset. Always verify `lineText`.
- After every `RESUME`, call `WAIT_FOR_PAUSE`. After 2 consecutive wait timeouts, `PAUSE` and widen logpoints instead of retrying.
- Wrap up: `xdebug_remove_breakpoint --owner agent`, restore disabled user breakpoints, `STOP` unneeded session, and report root cause with observed values + `path:line` evidence.

## Tools (`execute_tool(command="...")`)
- `xdebug_set_breakpoint [--filePath <p> --line <n>] [--breakpointId <id>] [--logExpression '<expr>'] [--condition '<expr>'] [--isLogMessage true|false] [--isLogStack true|false] [--temporary true|false] [--suspendPolicy ALL|THREAD|NONE] [--enabled true|false]`
- `xdebug_start_debugger_session [--configurationName <name>] | [--filePath <p> --line <n>] [--timeout <ms>] [--graceWaitMs <ms>] [--programArguments <s>] [--workingDirectory <p>] [--envs <map>]`
- `xdebug_get_debugger_status` | `xdebug_list_breakpoints [--filePath <p>]` | `xdebug_remove_breakpoint [--breakpointId <id>] [--filePath <p> --line <n>] [--owner agent|user]`
- `xdebug_control_session --action <STEP_INTO|STEP_OVER|STEP_OUT|RESUME|PAUSE|STOP|WAIT_FOR_PAUSE|DRAIN_EVENTS> [--sessionId <id>] [--timeout <ms>] [--eventsLimit <n>]`
- `xdebug_get_threads [--sessionId <id>] [--limit <n>] [--offset <n>]` | `xdebug_get_stack [--sessionId <id>] [--threadId <id>] [--limit <n>] [--offset <n>]`
- `xdebug_get_frame_values [--sessionId <id>] [--frameIndex <n>] --depth <n>` | `xdebug_get_value_by_path [--sessionId <id>] [--frameIndex <n>] --path <list> --depth <n>`
- `xdebug_evaluate_expression [--sessionId <id>] [--frameIndex <n>] --expression '<expr>' --depth <n>` | `xdebug_run_to_line [--sessionId <id>] --filePath <p> --line <n> [--timeout <ms>]`
- `xdebug_set_variable [--sessionId <id>] [--frameIndex <n>] --path <list> --newValue '<expr>'`
- `get_run_configurations [--filePath <p>]` | `execute_run_configuration [--configurationName <name>] | [--filePath <p> --line <n>] [--timeout <ms>] [--waitForExit true|false] [--programArguments <s>] [--workingDirectory <p>] [--envs <map>]`
