"""Tests for release tag and Android version automation."""

import pytest

from scripts.check_release_version import (
    ReleaseVersionError,
    parse_gradle_version,
    parse_release_tag,
    validate_tag_matches_app,
    validate_version_code,
)


def test_parse_stable_and_prerelease_tags():
    assert parse_release_tag("v0.3.4") == "0.3.4"
    assert parse_release_tag("v1.2.3-beta.1") == "1.2.3-beta.1"


@pytest.mark.parametrize("tag", ["0.3.4", "v0.3", "v0.3.4+build.7", "v01.3.4"])
def test_reject_invalid_release_tag(tag):
    with pytest.raises(ReleaseVersionError):
        parse_release_tag(tag)


def test_extract_gradle_version():
    source = 'versionCode = 12\nversionName = "0.3.4"\n'
    assert parse_gradle_version(source) == (12, "0.3.4")


def test_release_tag_must_match_app_version_name():
    validate_tag_matches_app("v0.3.4", "0.3.4")
    with pytest.raises(ReleaseVersionError, match="does not match"):
        validate_tag_matches_app("v0.3.4", "0.3.3")


def test_android_version_code_must_increase_over_every_previous_release():
    validate_version_code(12, [7, 8, 11])
    with pytest.raises(ReleaseVersionError, match="greater than"):
        validate_version_code(11, [7, 8, 11])


def test_repository_release_checks_historical_tags_and_version_code(tmp_path):
    import subprocess

    from scripts.check_release_version import validate_repository_release

    repo = tmp_path / "repo"
    repo.mkdir()
    subprocess.run(["git", "init", "-b", "main"], cwd=repo, check=True, capture_output=True)
    subprocess.run(["git", "config", "user.name", "Nova tests"], cwd=repo, check=True)
    subprocess.run(
        ["git", "config", "user.email", "nova-tests@example.invalid"], cwd=repo, check=True
    )
    version_file = repo / "app" / "build.gradle.kts"
    version_file.parent.mkdir()

    version_file.write_text('versionCode = 11\nversionName = "0.3.3"\n', encoding="utf-8")
    subprocess.run(["git", "add", "app/build.gradle.kts"], cwd=repo, check=True)
    subprocess.run(["git", "commit", "-m", "old release"], cwd=repo, check=True, capture_output=True)
    subprocess.run(["git", "tag", "v0.3.3"], cwd=repo, check=True)

    version_file.write_text('versionCode = 12\nversionName = "0.3.4"\n', encoding="utf-8")
    subprocess.run(["git", "commit", "-am", "new release"], cwd=repo, check=True, capture_output=True)
    subprocess.run(["git", "tag", "v0.3.4"], cwd=repo, check=True)

    assert validate_repository_release("v0.3.4", repo, version_file) == (12, "0.3.4")

    version_file.write_text('versionCode = 11\nversionName = "0.3.5"\n', encoding="utf-8")
    with pytest.raises(ReleaseVersionError, match="greater than"):
        validate_repository_release("v0.3.5", repo, version_file)


def test_android_version_code_must_be_positive():
    with pytest.raises(ReleaseVersionError, match="positive"):
        validate_version_code(0, [])
