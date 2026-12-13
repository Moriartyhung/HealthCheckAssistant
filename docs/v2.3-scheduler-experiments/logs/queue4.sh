#!/bin/bash
cd /home/claude/hca
export PYTHONPATH=/home/claude/rt/scheduler-prototype/src:scheduler-offline:scheduler-v23
while ! grep -q QUEUE3-DONE /home/claude/exp/queue3.log 2>/dev/null; do sleep 30; done
F=backend/src/main/resources/scheduler-demo-fixtures
for n in 030 050 100; do
  grep -q "scale-$n.json\", \"stations\": \[\"304" /home/claude/exp/res-lbjoint.jsonl 2>/dev/null || python3 scheduler-v23/experiments/lb_joint.py $F/integrated-scale-$n.json 300 auto >> /home/claude/exp/res-lbjoint.jsonl 2>>/home/claude/exp/queue4.log
done
echo QUEUE4-DONE >> /home/claude/exp/queue4.log
