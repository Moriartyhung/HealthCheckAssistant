#!/bin/bash
cd /home/claude/hca
export PYTHONPATH=/home/claude/rt/scheduler-prototype/src:scheduler-offline:scheduler-v23
while ! grep -q QUEUE9-DONE /home/claude/exp/queue9.log 2>/dev/null; do sleep 30; done
python3 scheduler-v23/experiments/run_dynamic.py /home/claude/exp/res-dynamic.jsonl /home/claude/exp/jobs-product2.jsonl >> /home/claude/exp/queue10.log 2>&1
cd backend && mvn -o -B test -Dtest='DynamicReplanIntegrationTest,DynamicRouteAnalysisTest,V23ReplanProtocolRealFlowTest,IntegratedDemoReplanRealFlowTest,V23RealizedScheduleVerificationTest' -Dscheduler.dynamic.python=/usr/local/bin/python3 -Dsurefire.failIfNoSpecifiedTests=false > /home/claude/exp/mvn-dynamic-final.log 2>&1
echo "MVN-EXIT $?" >> /home/claude/exp/queue10.log
echo QUEUE10-DONE >> /home/claude/exp/queue10.log
