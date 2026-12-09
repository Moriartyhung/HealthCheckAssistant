#!/bin/bash
cd /home/claude/hca/backend
while ! grep -q QUEUE7-DONE /home/claude/exp/queue7.log 2>/dev/null; do sleep 30; done
mvn -o -B test -Dtest='V22SchedulingAcceptanceTest,IntegratedDemoConcurrentCompletionRealFlowTest' -Dscheduler.dynamic.python=/usr/local/bin/python3 -Dscheduler.v22.acceptance=/usr/local/bin/python3 -Dscheduler.v22.sizes=10,30,50,100 -Dscheduler.v22.repeats=1 -Dsurefire.failIfNoSpecifiedTests=false > /home/claude/exp/mvn-acceptance-v23.log 2>&1
echo "MVN-EXIT $?" >> /home/claude/exp/queue8.log
mkdir -p /home/claude/exp/acceptance && cp -r target/v22-acceptance/* /home/claude/exp/acceptance/ 2>/dev/null
echo QUEUE8-DONE >> /home/claude/exp/queue8.log
