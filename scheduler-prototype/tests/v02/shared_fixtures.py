"""讀取 Codex 共用 fixture（shared-contract-fixtures/hc-scheduler-0.2 @ 385adde）的輔助程式。

tests/v02/shared/hc-scheduler-0.2/ 是從 origin/feature/v2-phase02f4c-demand-import
385adde792a14c6c991d43351f26ec2c908ca0e8 以 git show 逐檔複製，內容與 Git blob 逐 byte 相同，
不得修改。expectedStatus／expectedCode 是 Java 端預期（Codex 記錄 Java 已通過），本輪未重跑 Java。
"""
from __future__ import annotations

import hashlib
import json
from dataclasses import dataclass
from pathlib import Path

from hc_sched.v02.issues import Category, ValidationStatus
from hc_sched.v02.validate import SyntheticSelectionEvidence, ValidationReport, validate_json

SOURCE_COMMIT = "385adde792a14c6c991d43351f26ec2c908ca0e8"
ROOT = Path(__file__).resolve().parent / "shared" / "hc-scheduler-0.2"

# manifest 的 expectedStatus → Python ValidationStatus
STATUS_MAP = {
    "STRUCTURALLY_VALID_DRAFT": ValidationStatus.VALID,
    "INPUT_INVALID": ValidationStatus.INPUT_INVALID,
    "DATA_INCOMPLETE": ValidationStatus.DATA_INCOMPLETE,
    "INFEASIBLE": ValidationStatus.INFEASIBLE_PREPROCESS,
}
CATEGORY_OF = {
    "INPUT_INVALID": Category.INPUT_INVALID,
    "DATA_INCOMPLETE": Category.DATA_INCOMPLETE,
    "INFEASIBLE": Category.INFEASIBLE,
}


def manifest() -> dict:
    return json.loads((ROOT / "manifest.json").read_text(encoding="utf-8"))


def raw_sha256(path: Path) -> str:
    """28 §11.2：rawSha256 = SHA-256(檔案原始 bytes)，不做任何換行／BOM／空白正規化。"""
    return hashlib.sha256(path.read_bytes()).hexdigest()


@dataclass
class CaseResult:
    case: dict
    report: ValidationReport

    @property
    def expected_status(self) -> ValidationStatus:
        return STATUS_MAP[self.case["expectedStatus"]]

    @property
    def status_match(self) -> bool:
        return self.report.status is self.expected_status

    @property
    def code_match(self) -> bool:
        code = self.case["expectedCode"]
        if code is None:
            return not any(i.blocking for i in self.report.issues)
        cat = CATEGORY_OF[self.case["expectedStatus"]]
        return code in self.report.contract_codes(cat)

    @property
    def classification(self) -> str:
        java_accepts = self.case["expectedStatus"] == "STRUCTURALLY_VALID_DRAFT"
        py_accepts = self.report.status is ValidationStatus.VALID
        if self.status_match and self.code_match:
            return "BOTH_ACCEPT" if java_accepts else "BOTH_REJECT"
        if java_accepts != py_accepts or not self.status_match:
            return "MISMATCH_STATUS"
        return "MISMATCH_CODE"

    def to_dict(self) -> dict:
        r = self.report
        return {
            "caseId": self.case["caseId"],
            "inputFile": self.case["inputFile"],
            "javaExpected": {"status": self.case["expectedStatus"], "code": self.case["expectedCode"]},
            "python": {
                "status": r.status.value,
                "contractCodes": sorted(r.contract_codes()),
                "detailCodes": sorted(r.codes()),
            },
            "classification": self.classification,
        }


def evidence_for(case: dict) -> SyntheticSelectionEvidence | None:
    """manifest 的 syntheticSelectionEvidence 是測試 harness 的非 wire 合成證據，不是 payload 的一部分。"""
    ev = case.get("syntheticSelectionEvidence")
    return None if ev is None else SyntheticSelectionEvidence(ev)


def run_case(case: dict) -> CaseResult:
    return CaseResult(case, validate_json((ROOT / case["inputFile"]).read_bytes(),
                                          selection_evidence=evidence_for(case)))
