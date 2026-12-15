#!/usr/bin/env bash
set -euo pipefail

version=$1
artifact_path="com/ringcentral/ringcentral/$version"
artifact="ringcentral-$version"
staging_dir=build/staging-deploy
central_url="https://repo.maven.apache.org/maven2/$artifact_path"
publisher_url=https://central.sonatype.com/api/v1/publisher
release_dir=$(mktemp -d "${RUNNER_TEMP:-${TMPDIR:-/tmp}}/ringcentral-release.XXXXXX")
trap 'rm -r -- "$release_dir"' EXIT

for suffix in .jar -sources.jar -javadoc.jar .pom .module; do
    file="$staging_dir/$artifact_path/$artifact$suffix"
    for extension in '' .asc .md5 .sha1; do
        if [[ ! -s "$file$extension" ]]; then
            echo "Missing publication file: $file$extension" >&2
            exit 1
        fi
    done
done

jar_sha256=$(shasum -a 256 "$staging_dir/$artifact_path/$artifact.jar" | awk '{print $1}')
pom_sha256=$(shasum -a 256 "$staging_dir/$artifact_path/$artifact.pom" | awk '{print $1}')
source_commit=$(git rev-parse HEAD)
marker="<!-- maven-central-release: $source_commit $jar_sha256 $pom_sha256 -->"
release=$(gh api --paginate --slurp "repos/$GITHUB_REPOSITORY/releases?per_page=100" |
    jq -c --arg version "$version" 'first(.[][] | select(.tag_name == $version)) // {}')
if [[ $(jq -r '.draft' <<< "$release") == false ]]; then
    echo "GitHub release $version already exists."
    exit 0
fi
if [[ $(jq -r '.body // ""' <<< "$release") == *'<!-- maven-central-release:'* ]]; then
    if [[ $(jq -r '.body' <<< "$release") != *"$marker"* ]]; then
        echo "The pending GitHub release differs from the tagged build: $version" >&2
        exit 1
    fi
    echo "GitHub release $version is already queued for verification."
    exit 0
fi

pom_status=$(curl --silent --show-error --retry 3 --max-time 30 \
    --output /dev/null --write-out '%{http_code}' "$central_url/$artifact.pom")
case "$pom_status" in
    200) echo "Maven Central already serves $artifact." ;;
    404)
        : "${CENTRAL_TOKEN_USERNAME:?Set the CENTRAL_TOKEN_USERNAME GitHub Actions secret}"
        : "${CENTRAL_TOKEN_PASSWORD:?Set the CENTRAL_TOKEN_PASSWORD GitHub Actions secret}"
        authorization=$(printf '%s:%s' "$CENTRAL_TOKEN_USERNAME" "$CENTRAL_TOKEN_PASSWORD" | base64 | tr -d '\n')
        if [[ ${GITHUB_ACTIONS:-} == true ]]; then
            printf '::add-mask::%s\n' "$authorization"
        fi

        publisher() {
            printf 'header = "Authorization: Bearer %s"\n' "$authorization" |
                curl --config - --fail-with-body --silent --show-error --max-time 60 "$@"
        }

        bundle="$release_dir/central-bundle.zip"
        (cd "$staging_dir" && zip -qr "$bundle" "$artifact_path")
        deployment_id=$(publisher --form "bundle=@$bundle;type=application/octet-stream" \
            "$publisher_url/upload?name=$artifact&publishingType=AUTOMATIC")
        if [[ ! "$deployment_id" =~ ^[0-9a-fA-F-]{36}$ ]]; then
            echo 'Sonatype did not return a deployment ID.' >&2
            exit 1
        fi
        echo "Sonatype deployment: $deployment_id"

        ;;
    *) echo "Unexpected Maven Central HTTP status: $pom_status" >&2; exit 1 ;;
esac

notes_file="$release_dir/release-notes.md"
if [[ $(jq -r '.draft' <<< "$release") == true ]]; then
    jq -r '.body // ""' <<< "$release" > "$notes_file"
    printf '\n%s\n' "$marker" >> "$notes_file"
    gh release edit "$version" --repo "$GITHUB_REPOSITORY" --notes-file "$notes_file"
else
    previous_tag=$(git describe --tags --match '[0-9]*.[0-9]*.[0-9]*' --abbrev=0 HEAD^ 2>/dev/null || true)
    {
        printf '[Maven Central artifacts](%s/)\n' "$central_url"
        if [[ -n "$previous_tag" ]]; then
            printf '\n## Changes\n\n'
            git log --no-merges --format='- %s (%h)' "$previous_tag..HEAD"
            printf '\n[Full diff](https://github.com/%s/compare/%s...%s)\n' \
                "$GITHUB_REPOSITORY" "$previous_tag" "$version"
        fi
        printf '\n%s\n' "$marker"
    } > "$notes_file"
    gh release create "$version" --repo "$GITHUB_REPOSITORY" --verify-tag \
        --draft --title "$version" --notes-file "$notes_file"
fi
