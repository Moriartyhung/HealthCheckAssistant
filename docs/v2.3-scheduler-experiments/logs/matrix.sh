#!/bin/bash
cd /home/claude/hca
export PYTHONPATH=/home/claude/rt/scheduler-prototype/src:scheduler-offline:scheduler-v23
F=backend/src/main/resources/scheduler-demo-fixtures
O=/home/claude/exp/matrix
mkdir -p $O
R=scheduler-v23/experiments/run_initial.py
python3 $R $F/integrated-scale-100.json --engines v22warm,v23warm --wall 90 --workers 2 --seeds 1 2 3 --label m100-90 >> $O/m100-90.jsonl 2>>$O/err.log
for n in 010 030 050; do python3 $R $F/integrated-scale-$n.json --engines v22warm,v23warm --wall 5 30 90 --workers 2 --label m$n >> $O/m$n.jsonl 2>>$O/err.log; done
python3 $R $F/integrated-scale-100.json --engines v22warm,v23warm --wall 5 30 --workers 2 --label m100-short >> $O/m100-short.jsonl 2>>$O/err.log
echo DONE >> $O/err.log
