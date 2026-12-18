from training.mobile_profile import estimate_peak, kv_cache_bytes


def test_kv_cache_scales_with_context_and_batch():
    one = kv_cache_bytes(28, 512, 2, 128, "int8", 1)
    two = kv_cache_bytes(28, 1024, 2, 128, "int8", 1)
    four = kv_cache_bytes(28, 512, 2, 128, "int8", 4)
    assert two == one * 2
    assert four == one * 4


def test_repack_adds_a_second_model_sized_peak_buffer():
    common = dict(
        model_bytes=777_000_000,
        layers=28,
        context=512,
        kv_heads=2,
        head_dim=128,
        ram_gib=4.0,
        android_overhead_gib=0.5,
    )
    without = estimate_peak(**common, repack=False)
    with_repack = estimate_peak(**common, repack=True)
    assert with_repack.repack_bytes == 777_000_000
    assert with_repack.peak_bytes - without.peak_bytes == 777_000_000


def test_iq3_candidate_is_rejected_on_1_5_gib_with_android_reserve():
    estimate = estimate_peak(
        model_bytes=777_000_000,
        layers=28,
        context=512,
        kv_heads=2,
        head_dim=128,
        ram_gib=1.5,
        android_overhead_gib=0.5,
        repack=False,
    )
    assert not estimate.fits


def test_small_model_is_candidate_on_1_5_gib_without_repack():
    estimate = estimate_peak(
        model_bytes=398_000_000,
        layers=24,
        context=512,
        kv_heads=2,
        head_dim=64,
        ram_gib=1.5,
        android_overhead_gib=0.25,
        repack=False,
    )
    assert estimate.fits
