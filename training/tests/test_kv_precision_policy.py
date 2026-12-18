import pytest

from training.kv_precision_policy import KVPrecision, plan_kv_precision, plan_to_dict


PRECISIONS = (
    KVPrecision("q2_k_q2_v", 2, 2),
    KVPrecision("q4_k_q2_v", 4, 2),
    KVPrecision("q4_k_q4_v", 4, 4),
)


def test_minimum_layout_fits_and_high_importance_layer_gets_upgrade():
    kwargs = dict(
        importances=[0.1, 1.0, 0.2],
        context_tokens=128,
        kv_heads=2,
        head_dim=8,
        precisions=PRECISIONS,
    )
    minimum = plan_kv_precision(**kwargs, budget_bytes=3584)
    assert minimum.fits
    assert minimum.layers[1].precision.name == "q4_k_q2_v"
    assert minimum.layers[0].precision.name == "q2_k_q2_v"


def test_planner_never_exceeds_budget():
    plan = plan_kv_precision(
        importances=[0.1, 0.5, 0.9, 0.2],
        context_tokens=256,
        kv_heads=4,
        head_dim=16,
        budget_bytes=50000,
        precisions=PRECISIONS,
    )
    assert plan.fits
    assert plan.total_bytes <= 50000


def test_too_small_budget_is_rejected():
    with pytest.raises(ValueError, match="minimum KV layout"):
        plan_kv_precision(
            importances=[1.0, 1.0],
            context_tokens=128,
            kv_heads=2,
            head_dim=8,
            budget_bytes=1,
            precisions=PRECISIONS,
        )


def test_invalid_importance_is_rejected():
    with pytest.raises(ValueError, match="non-negative"):
        plan_kv_precision(
            importances=[1.0, -0.1],
            context_tokens=128,
            kv_heads=2,
            head_dim=8,
            budget_bytes=10000,
            precisions=PRECISIONS,
        )


def test_json_export_has_stable_runtime_fields():
    plan = plan_kv_precision(
        importances=[0.2, 0.8],
        context_tokens=128,
        kv_heads=2,
        head_dim=8,
        budget_bytes=4096,
        precisions=PRECISIONS,
    )
    payload = plan_to_dict(plan)
    assert payload["fits"] is True
    assert payload["total_bytes"] == plan.total_bytes
    assert payload["layers"][1]["precision"]["k_bits"] in {2, 4, 8}


def test_default_profile_can_assign_different_k_and_v_bits():
    plan = plan_kv_precision(
        importances=[0.1, 1.0],
        context_tokens=128,
        kv_heads=2,
        head_dim=8,
        budget_bytes=3072,
    )
    selected = plan.layers[1].precision
    assert selected.k_bits != selected.v_bits
