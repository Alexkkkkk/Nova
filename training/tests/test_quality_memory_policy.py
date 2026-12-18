from training.quality_memory_policy import Candidate, Policy, choose, eligible, pareto_frontier


CANDIDATES = [
    Candidate("1.5B-IQ3", 1230, 89.0, 5.5, 512, "IQ3_M"),
    Candidate("0.5B-Q4", 624, 82.0, 8.0, 512, "Q4_0"),
    Candidate("0.5B-Q2", 590, 73.0, 8.5, 512, "Q2_K"),
]


def test_memory_and_quality_floor_selects_best_fitting_model():
    chosen = choose(CANDIDATES, Policy(max_peak_rss_mb=1000, min_quality_pct=70))
    assert chosen is not None
    assert chosen.name == "0.5B-Q4"


def test_quality_floor_can_reject_all_candidates():
    assert choose(CANDIDATES, Policy(max_peak_rss_mb=1000, min_quality_pct=85)) is None


def test_frontier_removes_dominated_candidate():
    frontier = pareto_frontier(CANDIDATES)
    assert {candidate.name for candidate in frontier} == {"1.5B-IQ3", "0.5B-Q4", "0.5B-Q2"}
    assert eligible(CANDIDATES, Policy(max_peak_rss_mb=650)) == CANDIDATES[1:]
