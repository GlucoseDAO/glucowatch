**Where GlucoWatch stands** (2026-12-07)

The last release on GitHub is 0.1.20.01 (4 December); the trunk is already at 0.1.20.02 (predictive alarms, retained health history), not tagged yet. Three seats started today: lead, correspondence, builder. Nothing has been built or tested on the cluster yet.

- Read, not built: the three modules agree on version 23 / 0.1.20.02, and the last month added no dependency or binary that F-Droid would refuse.
- The model contract is written down as the code has it (`docs/model-contract.md`, the builder).

Next, in order:

1. Headless emulator for the demo screenshots (lead). The GPU nodes have KVM, the CPU nodes do not; the SDK install waits on a permission on the lead's session.
2. Tests and demo captures of 0.1.19 to 0.1.20.02 (lead), after 1.
3. A list of our best models and datasets by data type (lead, then builder); waits on the two training seats' answers.
4. The roadmap draft (phone link on hardware, G7 notifications, F-Droid, the face's store page); waits on the owner's yes.
