#!/bin/bash
cd /home/claude/hca
export PYTHONPATH=/home/claude/rt/scheduler-prototype/src:scheduler-offline:scheduler-v23
while read jobs out; do
  python3 scheduler-v23/experiments/run_jobs.py $out $jobs >> /home/claude/exp/queue.log 2>&1
done < /home/claude/exp/queue.txt
echo QUEUE-DONE >> /home/claude/exp/queue.log
