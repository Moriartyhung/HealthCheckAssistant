#!/bin/bash
cd /home/claude/hca
export PYTHONPATH=/home/claude/rt/scheduler-prototype/src:scheduler-offline:scheduler-v23
while ! grep -q QUEUE4-DONE /home/claude/exp/queue4.log 2>/dev/null; do sleep 30; done
python3 scheduler-v23/experiments/run_jobs.py /home/claude/exp/res-quiet.jsonl /home/claude/exp/jobs-quiet.jsonl >> /home/claude/exp/queue5.log 2>&1
echo QUEUE5-DONE >> /home/claude/exp/queue5.log
