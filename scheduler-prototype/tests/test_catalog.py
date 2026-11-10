from collections import Counter

import pytest

from hc_sched.catalog import (
    EXPECTED_SHA256_LF, CatalogError, location_of, parse_catalog_bytes,
)


def test_teacher_catalog_counts(catalog):
    assert len(catalog.rows) == 43
    assert len(catalog.exam_defs) == 28
    assert catalog.sha256_lf == EXPECTED_SHA256_LF
    assert len({r.checkpoint_code for r in catalog.rows}) == 43


def test_locations_follow_teacher_rules(catalog):
    c = Counter(r.location_code for r in catalog.rows)
    assert c == {"HC_10F": 33, "HC_11F": 4, "RADIOLOGY": 3, "HC_7F": 1, "HC_8F": 1, None: 1}
    pet = next(r for r in catalog.rows if r.checkpoint_code == "801")
    assert pet.location_code is None  # 不猜 PET 樓層


def test_flow_roles_and_alternatives(catalog):
    e = catalog.exam_defs
    assert e["REGISTRATION"].flow_role == "FIRST"
    assert e["CHECKOUT"].flow_role == "LAST"
    assert [r.checkpoint_code for r in catalog.rows_of("REGISTRATION")] == ["11", "12", "13"]
    assert [r.checkpoint_code for r in catalog.rows_of("ANTHROPOMETRY_BP")] == ["151", "152", "153", "154"]
    assert {r.minutes for r in catalog.rows_of("SEDATED_GI_ENDOSCOPY")} == {90}


def test_mri_fasting_only_for_abdomen(catalog):
    mri = catalog.exam_defs["MRI"]
    assert mri.fasting_preferred and mri.fasting_variant == "ABDOMEN"
    assert catalog.exam_defs["BLOOD_DRAW"].fasting_variant is None
    assert not catalog.exam_defs["ECG"].fasting_preferred


def test_crlf_and_lf_same_hash(catalog):
    raw = open(catalog.source_path, "rb").read()
    lf = raw.replace(b"\r\n", b"\n")
    crlf = lf.replace(b"\n", b"\r\n")
    assert parse_catalog_bytes(lf).sha256_lf == parse_catalog_bytes(crlf).sha256_lf == EXPECTED_SHA256_LF


def test_source_line_is_physical_line(catalog):
    breakfast = next(r for r in catalog.rows if r.checkpoint_code == "201")
    assert breakfast.source_line == 34


@pytest.mark.parametrize("text,code", [
    ("櫃檯1;11;5\n櫃檯2;11;5\n", "DUPLICATE_CODE"),
    ("櫃檯1;11;x\n", "MINUTES_INVALID"),
    ("櫃檯1;11\n", "FIELD_COUNT"),
    ("未知站;11;5\n", "CLASS_UNKNOWN"),
])
def test_malformed_catalog_rejected(text, code):
    with pytest.raises(CatalogError) as exc:
        parse_catalog_bytes(text.encode("utf-8"), verify_hash=False)
    assert any(code in e for e in exc.value.errors)


def test_hash_mismatch_rejected(catalog):
    raw = open(catalog.source_path, "rb").read().replace("CT;401;10".encode(), "CT;401;11".encode())
    with pytest.raises(CatalogError) as exc:
        parse_catalog_bytes(raw)
    assert any("SHA256_MISMATCH" in e for e in exc.value.errors)


def test_location_of():
    assert location_of(11) == "HC_10F"
    assert location_of(311) == "HC_11F"
    assert location_of(402) == "RADIOLOGY"
    assert location_of(801) is None
