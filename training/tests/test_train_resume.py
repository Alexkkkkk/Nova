"""Tests for optimizer/scheduler checkpoint continuity."""
from __future__ import annotations

import pytest

torch = pytest.importorskip("torch")

from training.train import restore_scheduler


def _optimizer_and_scheduler():
    parameter = torch.nn.Parameter(torch.tensor(1.0))
    optimizer = torch.optim.SGD([parameter], lr=0.1)
    scheduler = torch.optim.lr_scheduler.CosineAnnealingLR(optimizer, T_max=10)
    return optimizer, scheduler


def test_resume_restores_cosine_scheduler_position_and_learning_rate():
    optimizer, scheduler = _optimizer_and_scheduler()
    for _ in range(3):
        optimizer.step()
        scheduler.step()
    checkpoint = {
        "optimizer": optimizer.state_dict(),
        "scheduler": scheduler.state_dict(),
        "step": 3,
    }
    expected = scheduler.state_dict()
    expected_optimizer_lr = optimizer.param_groups[0]["lr"]

    resumed_optimizer, resumed_scheduler = _optimizer_and_scheduler()
    resumed_optimizer.load_state_dict(checkpoint["optimizer"])
    restore_scheduler(resumed_scheduler, resumed_optimizer, checkpoint, start_step=3, total_steps=10)

    assert resumed_scheduler.last_epoch == expected["last_epoch"] == 3
    assert resumed_optimizer.param_groups[0]["lr"] == pytest.approx(expected_optimizer_lr)

    scheduler.step()
    resumed_scheduler.step()
    assert resumed_optimizer.param_groups[0]["lr"] == pytest.approx(optimizer.param_groups[0]["lr"])


def test_legacy_checkpoint_restores_scheduler_step_from_optimizer_lr():
    optimizer, scheduler = _optimizer_and_scheduler()
    for _ in range(4):
        optimizer.step()
        scheduler.step()
    checkpoint = {"optimizer": optimizer.state_dict(), "step": 4}
    expected_lr = optimizer.param_groups[0]["lr"]

    resumed_optimizer, resumed_scheduler = _optimizer_and_scheduler()
    resumed_optimizer.load_state_dict(checkpoint["optimizer"])
    restore_scheduler(resumed_scheduler, resumed_optimizer, checkpoint, start_step=4, total_steps=10)

    assert resumed_scheduler.last_epoch == 4
    assert resumed_optimizer.param_groups[0]["lr"] == pytest.approx(expected_lr)
