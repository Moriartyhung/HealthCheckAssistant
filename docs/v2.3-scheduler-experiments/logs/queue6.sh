#!/bin/bash
cd /home/claude/hca
export PYTHONPATH=/home/claude/rt/scheduler-prototype/src:scheduler-offline:scheduler-v23
while ! grep -q QUEUE5-DONE /home/claude/exp/queue5.log 2>/dev/null; do sleep 30; done
python3 scheduler-v23/experiments/run_dynamic.py /home/claude/exp/res-dynamic.jsonl /home/claude/exp/jobs-dynamic2.jsonl >> /home/claude/exp/queue6.log 2>&1
echo QUEUE6-DONE >> /home/claude/exp/queue6.log
