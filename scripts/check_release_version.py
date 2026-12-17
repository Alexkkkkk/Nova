#!/usr/bin/env python3
"""Validate that a release tag matches the Android version and advances versionCode."""

from __future__ import annotations

import argparse
import re
import subprocess
import sys
from pathlib import Path

TAG_PATTERN = re.compile(
    r"^v(?P<version>(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)\.(?:0|[1-9]\d*)"
    r"(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?)$"
)
VERSION_CODE_PATTERN = re.compile(r"^\s*versionCode\s*=\s*(\d+)\s*$", re.MULTILINE)
VERSION_NAME_PATTERN = re.compile(r'^\s*versionName\s*=\s*"([^"]+)"\s*$', re.MULTILINE)


class ReleaseVersionError(ValueError):
    """Raised when a tag or app version is not safe to release."""


def parse_release_tag(tag: str) -> str:
    """Return the version represented by a strict vMAJOR.MINOR.PATCH tag."""
    match = TAG_PATTERN.fullmatch(tag)
    if match is None:
        raise ReleaseVersionError(
            f"Invalid release tag {tag!r}; expected vMAJOR.MINOR.PATCH or a prerelease suffix."
        )
    return match.group("version")


def parse_gradle_version(source: str) -> tuple[int, str]:
    """Extract versionCode/versionName from the Android module Gradle file."""
    code_match = VERSION_CODE_PATTERN.search(source)
    name_match = VERSION_NAME_PATTERN.search(source)
    if code_match is None or name_match is None:
        raise ReleaseVersionError("Could not read versionCode and versionName from app/build.gradle.kts.")
    code = int(code_match.group(1))
    if code < 1:
        raise ReleaseVersionError("versionCode must be a positive integer.")
    return code, name_match.group(1)


def validate_tag_matches_app(tag: str, version_name: str) -> None:
    """Reject release tags which do not match the app's declared versionName."""
    tag_version = parse_release_tag(tag)
    if tag_version != version_name:
        raise ReleaseVersionError(
            f"Tag version {tag_version!r} does not match app versionName {version_name!r}."
        )


def validate_version_code(current: int, previous_codes: list[int]) -> None:
    """Require a strictly increasing Android versionCode compared with all prior tags."""
    if current < 1:
        raise ReleaseVersionError("versionCode must be a positive integer.")
    if previous_codes and current <= max(previous_codes):
        raise ReleaseVersionError(
            f"versionCode {current} must be greater than the highest previous release code "
            f"({max(previous_codes)})."
        )


def _git_output(repo: Path, *args: str) -> str:
    result = subprocess.run(
        ["git", *args], cwd=repo, check=True, capture_output=True, text=True
    )
    return result.stdout


def validate_repository_release(tag: str, repo: Path, version_file: Path) -> tuple[int, str]:
    """Validate this tag against the worktree and every previously published v* tag."""
    repo = repo.resolve()
    version_file = version_file.resolve()
    try:
        relative_version_file = version_file.relative_to(repo)
    except ValueError as error:
        raise ReleaseVersionError("The version file must be inside the repository.") from error
    source = version_file.read_text(encoding="utf-8")
    current_code, version_name = parse_gradle_version(source)
    validate_tag_matches_app(tag, version_name)

    previous_tags = _git_output(repo, "tag", "--list", "v*").splitlines()
    previous_codes: list[int] = []
    for previous_tag in previous_tags:
        if previous_tag == tag:
            continue
        previous_source = _git_output(
            repo, "show", f"{previous_tag}:{relative_version_file.as_posix()}"
        )
        previous_code, _ = parse_gradle_version(previous_source)
        previous_codes.append(previous_code)
    validate_version_code(current_code, previous_codes)
    return current_code, version_name


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--tag", required=True, help="Release tag, for example v0.3.4")
    parser.add_argument("--repo", type=Path, default=Path.cwd())
    parser.add_argument("--version-file", type=Path, default=Path("app/build.gradle.kts"))
    args = parser.parse_args(argv)

    repo = args.repo.resolve()
    version_file = args.version_file
    if not version_file.is_absolute():
        version_file = repo / version_file
    try:
        code, name = validate_repository_release(args.tag, repo, version_file)
    except (OSError, subprocess.CalledProcessError, ReleaseVersionError) as error:
        print(f"Release validation failed: {error}", file=sys.stderr)
        return 1

    print(f"Release tag {args.tag} validated: versionName={name}, versionCode={code}.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
