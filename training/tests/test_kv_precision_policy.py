import pytest

from training.kv_precision_policy import KVPrecision, plan_kv_precision


PRECISIONS = (
    KVPrecision("q2_asymmetric", 2, 2),
    KVPrecision("q4_asymmetric", 4, 4),
    KVPrecision("q8_asymmetric", 8, 8),
)


def test_minimum_layout_fits_and_high_importance_layer_gets_upgrade():
    kwargs = dict(
        importances=[0.1, 1.0, 0.2],
        context_tokens=128,
        kv_heads=2,
        head_dim=8,
        precisions=PRECISIONS,
    )
    minimum = plan_kv_precision(**kwargs, budget_bytes=4096)
    assert minimum.fits
    assert minimum.layers[1].precision.name == "q4_asymmetric"
    assert minimum.layers[0].precision.name == "q2_asymmetric"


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
