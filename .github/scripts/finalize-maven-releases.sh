#!/usr/bin/env bash
set -euo pipefail

release_dir=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/ringcentral-release.XXXXXX")
trap 'rm -r -- "$release_dir"' EXIT

pending=$(gh api --paginate --slurp "repos/$GITHUB_REPOSITORY/releases?per_page=100" |
    jq -c '.[][] | select(.draft and (.tag_name | test("^[0-9]+\\.[0-9]+\\.[0-9]+$"))) |
        select(.body // "" | contains("<!-- maven-central-release:"))')

finalize() {
    local release=$1 version marker commit jar_sha256 pom_sha256 base pom jar status date latest make_latest
    version=$(jq -r '.tag_name' <<< "$release") || return 1
    marker=$(jq -er '.body | scan("<!-- maven-central-release: ([a-f0-9]{40}) ([a-f0-9]{64}) ([a-f0-9]{64}) -->") | join(" ")' <<< "$release") || return 1
    read -r commit jar_sha256 pom_sha256 <<< "$marker"
    base="https://repo.maven.apache.org/maven2/com/ringcentral/ringcentral/$version"
    pom="$release_dir/ringcentral-$version.pom"
    jar="$release_dir/ringcentral-$version.jar"

    status=$(curl --silent --show-error --retry 2 --max-time 30 --dump-header "$release_dir/headers" \
        --output "$pom" --write-out '%{http_code}' "$base/ringcentral-$version.pom") || return 1
    case "$status" in
        404) echo "Maven Central is still publishing $version."; return 0 ;;
        200) ;;
        *) echo "Unexpected Maven Central HTTP status for $version: $status" >&2; return 1 ;;
    esac
    status=$(curl --silent --show-error --retry 2 --max-time 30 \
        --output "$jar" --write-out '%{http_code}' "$base/ringcentral-$version.jar") || return 1
    case "$status" in
        404) echo "Maven Central is still publishing the JAR for $version."; return 0 ;;
        200) ;;
        *) echo "Unexpected Maven Central HTTP status for $version: $status" >&2; return 1 ;;
    esac

    if ! printf '%s  %s\n%s  %s\n' "$jar_sha256" "$jar" "$pom_sha256" "$pom" | shasum -a 256 --check; then
        echo "Maven Central artifacts for $version differ from the staged build." >&2
        return 1
    fi
    if [[ $(gh api "repos/$GITHUB_REPOSITORY/commits/$version" --jq .sha) != "$commit" ]]; then
        echo "The GitHub tag for $version no longer points to the submitted commit." >&2
        return 1
    fi
    mvn --batch-mode --no-transfer-progress "-Dmaven.repo.local=$release_dir/consumer-$version" \
        org.apache.maven.plugins:maven-dependency-plugin:3.9.0:get \
        "-Dartifact=com.ringcentral:ringcentral:$version" || return 1

    date=$(awk 'tolower($1) == "last-modified:" { print $3, $4, $5 }' "$release_dir/headers")
    if [[ -z "$date" ]]; then
        echo "Maven Central did not return a publication date for $version." >&2
        return 1
    fi
    {
        printf 'Published to Maven Central on **%s (UTC)**.\n\n' "$date"
        jq -r '.body | split("\n") | map(select(startswith("<!-- maven-central-release:") | not)) | join("\n")' <<< "$release"
    } > "$release_dir/release-notes.md"

    latest=$(gh release view --repo "$GITHUB_REPOSITORY" --json tagName --jq .tagName) || return 1
    make_latest=false
    if [[ $(printf '%s\n%s\n' "${latest#v}" "$version" | sort -V | tail -n 1) == "$version" ]]; then
        make_latest=true
    fi
    gh release edit "$version" --repo "$GITHUB_REPOSITORY" --draft=false \
        --latest="$make_latest" --notes-file "$release_dir/release-notes.md"
}

result=0
while IFS= read -r release; do
    if [[ -n "$release" ]] && ! finalize "$release"; then
        result=1
    fi
done <<< "$pending"
exit "$result"
