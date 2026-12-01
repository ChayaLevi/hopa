# Backend development plan

Status: **weeks 1–2 implemented on `main`; week 3 starting.** Written
2026-11-15, updated 2026-12-01. Owners: Amir (lane A: live path), Batya (lane B:
stored data and hosting).

The eight-week scope, the gates and the two-engineer split live in
[`weekly-plan.md`](weekly-plan.md). This folder is the execution side of that
plan: one file per week, written before the week starts and ticked with evidence
as it lands.

| Week | File | Status |
|---|---|---|
| 1 · 15–19 Nov | [`week1.md`](week1.md) | implemented (evidence: [`B1-gateway.md`](../../evidence/B1-gateway.md)) |
| 2 · 22–26 Nov | [`week2.md`](week2.md) | implemented (evidence: [`B2-accounts.md`](../../evidence/B2-accounts.md)) |
| — | [`pairing-and-console-design.md`](pairing-and-console-design.md) | implemented 2026-12-01; detector/screenshot pass open |

Week 1's own §12 checklist was never ticked after execution; `B1-gateway.md` is
its record. Week 2's checklist is complete (23/23).

Executable slices: [`tasks/week1.md`](tasks/week1.md) is slice A (contracts,
skeleton, codec, mock clients); [`tasks/week1b.md`](tasks/week1b.md) is slice B
(Postgres, RLS, pairing, wake, traces, Render deploy). Week 2's slices are
[`tasks/week2a.md`](tasks/week2a.md) (key model, admission, diag, sidecar) and
[`tasks/week2b.md`](tasks/week2b.md) (accounts, console, Android); sync v0 has
its own slice in [`tasks/week2-sync.md`](tasks/week2-sync.md). Design source for week 2:
[`docs/superpowers/specs/2026-11-22-pairing-accounts-design.md`](../../../superpowers/specs/2026-11-22-pairing-accounts-design.md).

Count a week with:

```bash
python tools/scripts/plan-status.py --plan docs/project/plan/backend
```

Rules, unchanged from the other plans:

- A box is ticked only when the behaviour exists **and** an artifact proves it
  (PR, CI run, test name, deployed trace id). No evidence, no tick.
- `spec/` changes and their handlers land in the same pull request.
- A week that misses its exit check carries the gap into the next week instead
  of lowering the check.

## Tracking

The RFC for all eight weeks is
[agents-demo/hopa#32](https://github.com/agents-demo/hopa/issues/32). Each weekly
pull request carries `Part of #32` and ticks its row there.
