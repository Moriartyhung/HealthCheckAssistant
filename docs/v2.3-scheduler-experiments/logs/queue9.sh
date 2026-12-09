#!/bin/bash
cd /home/claude/hca
export PYTHONPATH=/home/claude/rt/scheduler-prototype/src:scheduler-offline:scheduler-v23
while ! grep -q QUEUE8-DONE /home/claude/exp/queue8.log 2>/dev/null; do sleep 30; done
python3 scheduler-v23/experiments/run_jobs.py /home/claude/exp/res-r3.jsonl /home/claude/exp/jobs-r3.jsonl >> /home/claude/exp/queue9.log 2>&1
echo QUEUE9-DONE >> /home/claude/exp/queue9.log
