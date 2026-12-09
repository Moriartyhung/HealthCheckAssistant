#!/bin/bash
cd /home/claude/hca
export PYTHONPATH=/home/claude/rt/scheduler-prototype/src:scheduler-offline:scheduler-v23
while ! grep -q QUEUE2-DONE /home/claude/exp/queue2.log 2>/dev/null; do sleep 30; done
python3 scheduler-v23/experiments/run_pareto.py /home/claude/exp/res-pareto.jsonl >> /home/claude/exp/queue3.log 2>&1
python3 scheduler-v23/experiments/run_jobs.py /home/claude/exp/res-extra.jsonl /home/claude/exp/jobs-extra.jsonl >> /home/claude/exp/queue3.log 2>&1
echo QUEUE3-DONE >> /home/claude/exp/queue3.log
