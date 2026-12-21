# Team acquisition experiment

Use /npc teamacquire g1 minecraft:stick 16 with one to eight awake bots on standing orders. The count is additional output across the group. Items stay with each worker. Normal craft acceptance cancels training and clears formation.

A server-thread TeamGoal survives across ticks and multiple craft orders. Each worker reserves one batch in constant time. The existing craft planner and skills handle execution. Success increases the preferred batch by one up to 32. Failure releases the reservation, halves the preference and delays that worker 200 game ticks. Six failures close bidding while current batches drain. A replacement order withdraws that worker on its next brain tick.

The command uses zero strategic calls. An optional Java strategy can supply one initial batch size per goal (1-32, otherwise 8). Only the integer is used. Team orders and their nested steps bypass stuck inference. No model service is wired to this experiment.

Limits include tick-order bias, partial failed batches potentially producing surplus, and no lease expiry for unloaded workers. Team state and learning are session-only. Restart can leave a persisted individual craft order without its team. Keep workers loaded. There is no shared delivery, restart reconciliation or live validation.

Run gradlew test. TeamGoalTest simulates two slots and counts strategy invocations. It does not exercise Minecraft entities, real inference or world interaction.
