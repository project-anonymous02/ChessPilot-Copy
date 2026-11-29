# Adaptive Auto Move Time Budget

## Meaning of the budget

The selected value is the maximum accumulated intentional wait introduced by
the Auto Move scheduler. It does not include Stockfish search time, network
latency unrelated to the scheduler, or the opponent's thinking time.

A zero-minute budget means immediate scheduling. A positive budget is consumed
only by elapsed time between scheduling and dispatch/cancellation. Every
recording is clamped to the remaining allowance.

## Adaptive allocation

The allocator estimates an engine-action horizon by phase:

- Opening: 10 expected engine actions.
- Middlegame: 12 expected engine actions.
- Endgame: 8 expected engine actions.

When Ignore Side is selected, the horizon is doubled because both colors may
be scheduled by the engine.

The expected phase weights are 0.85 for opening, 1.0 for middlegame, and 1.15
for endgame. The allocator divides the *current remaining budget* by the
weighted remaining horizon and selects the current phase's weighted share.
A bounded 5% jitter avoids identical delays; every next move is recalculated
from the actual remaining budget, not from a pre-generated random schedule.

The phase detector uses FEN material counts and the fullmove number as a
heuristic. It is not a chess evaluation function and cannot predict checkmate.
Detected phases only move forward during one manager lifetime to prevent
material changes or promotions from oscillating the estimate backwards.

## Safety properties

- No single scheduled delay is greater than 30 seconds.
- No requested delay is greater than the current remaining budget.
- Actual elapsed wait, including cancelled waits, is recorded.
- Previewing an active wait for the UI does not mutate accounting.
- Timer callbacks re-check elapsed time before dispatch.
- Position and scheduler-generation checks remain in place.

The manager is recreated using the existing Activity lifecycle/settings behavior.
No separate game-session manager is introduced. A navigation or explicit budget
change therefore starts a new manager, consistent with the existing behavior.

## Known limits

The horizon is a planning estimate, not a prediction of the exact number of
moves to mate. If a game lasts longer than estimated, the remaining budget is
rebalanced and may eventually reach zero; subsequent moves then have no
intentional delay. If a game ends early, unused budget stays unused.

Android scheduling can wake later than requested under load or while the
process is backgrounded. The application accounts the measured elapsed wait
and clamps its recorded consumption, but an OS scheduling pause cannot be
prevented with millisecond precision.
