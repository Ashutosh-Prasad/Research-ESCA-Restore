"""Single production safety decision function used by training audits and ablations."""

from __future__ import annotations


HARD_EXCLUSION_SURFACES = frozenset({"BUILDING_URBAN", "WATER_BODY"})


def apply_safety_decision(raw_prediction: int, surface_type: str, slope_deg: float) -> int:
    """Apply the documented deterministic exclusion policy to one prediction."""
    if surface_type in HARD_EXCLUSION_SURFACES:
        return 0
    if slope_deg > 35.0:
        return 0
    if surface_type == "BARREN" and slope_deg > 30.0:
        return 0
    return int(raw_prediction)
