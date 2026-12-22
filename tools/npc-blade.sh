#!/usr/bin/env bash
set -eu
case "$1" in
  21) java=/usr/bin/java ;;
  25) java=/home/tester/autis/java/jre25/bin/java ;;
  *) exit 2 ;;
esac
cd "$(dirname "$0")"
"$java" -version
(cd unit && timeout 3m "$java" -cp '.:*' BladeUnit)
dir=$(mktemp -d "$PWD/java$1.XXXXXX")
echo "$dir"
cp -r base/* "$dir/"
cd "$dir"
cp /home/tester/autis/server/eula.txt .
ln -s /home/tester/autis/server/libraries .
printf 'server-ip=127.0.0.1\nserver-port=0\nonline-mode=false\n' >server.properties
result=0
timeout 35m "$java" -Xmx5G -Djava.awt.headless=true \
  -Dneoforge.enableGameTest=true -Dneoforge.gameTestServer=true \
  -Dneoforge.enabledGameTestNamespaces=autisnautics_npc -Dautisnautics_npc.equipmentAudit=true -Dautisnautics_npc.debug=true \
  @libraries/net/neoforged/neoforge/21.1.265/unix_args.txt nogui >server.log 2>&1 || result=$?
grep -E 'GAME TESTS COMPLETE|All [0-9]+ required tests passed|NPC_TEST_FAILED|Failed to start|ERROR|FATAL' server.log | tail -10 | cut -c1-220
test "$result" -eq 0
grep -q 'npc_team_checkpoint' server.log
grep -qE 'All [1-9][0-9]* required tests passed' server.log
