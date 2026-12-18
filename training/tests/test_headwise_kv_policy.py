import pytest

from training.headwise_kv_policy import allocate_head_tokens


def test_high_importance_head_receives_more_tokens():
    plan = allocate_head_tokens(
        importances=[[0.1, 1.0], [0.2, 0.3]],
        requested_tokens=20,
        min_tokens=2,
        max_tokens=10,
    )
    assert plan.fully_allocated
    assert plan.total_tokens == 20
    assert plan.budgets[1].tokens > plan.budgets[0].tokens


def test_caps_are_respected_when_budget_is_too_large():
    plan = allocate_head_tokens(
        importances=[[1.0, 0.5]],
        requested_tokens=100,
        min_tokens=2,
        max_tokens=4,
    )
    assert plan.total_tokens == 8
    assert not plan.fully_allocated
    assert all(item.tokens <= 4 for item in plan.budgets)


def test_budget_below_minimum_is_rejected():
    with pytest.raises(ValueError, match="smaller than head minimums"):
        allocate_head_tokens(
            importances=[[1.0, 0.5]],
            requested_tokens=3,
            min_tokens=2,
            max_tokens=4,
        )


def test_negative_importance_is_rejected():
    with pytest.raises(ValueError, match="non-negative"):
        allocate_head_tokens(
            importances=[[1.0, -0.1]],
            requested_tokens=10,
            min_tokens=1,
            max_tokens=4,
        )
