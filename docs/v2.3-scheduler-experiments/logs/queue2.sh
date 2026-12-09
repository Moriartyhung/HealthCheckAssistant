#!/bin/bash
cd /home/claude/hca
export PYTHONPATH=/home/claude/rt/scheduler-prototype/src:scheduler-offline:scheduler-v23
while ! grep -q QUEUE-DONE /home/claude/exp/queue.log; do sleep 30; done
if ! grep -q REGRESSION-DONE /home/claude/exp/queue2.log 2>/dev/null; then
  (cd backend && mvn -o -B test -Dscheduler.dynamic.python=/usr/local/bin/python3 > /home/claude/exp/mvn-full-v23.log 2>&1)
  echo "MVN-EXIT $?" >> /home/claude/exp/queue2.log
  (cd frontend && npx tsc -b > /home/claude/exp/fe-tsc.log 2>&1; echo "TSC-EXIT $?" >> /home/claude/exp/queue2.log; npx vitest run > /home/claude/exp/fe-vitest.log 2>&1; echo "VITEST-EXIT $?" >> /home/claude/exp/queue2.log)
  echo REGRESSION-DONE >> /home/claude/exp/queue2.log
fi
python3 scheduler-v23/experiments/run_dynamic.py /home/claude/exp/res-dynamic.jsonl /home/claude/exp/jobs-dynamic.jsonl >> /home/claude/exp/queue2.log 2>&1
echo QUEUE2-DONE >> /home/claude/exp/queue2.log
