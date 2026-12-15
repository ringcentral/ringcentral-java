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

release=$(gh api --paginate --slurp "repos/$GITHUB_REPOSITORY/releases?per_page=100" |
    jq -c --arg version "$version" 'first(.[][] | select(.tag_name == $version)) // {}')
draft=$(jq -r '.draft' <<< "$release")
if [[ "$draft" == false ]]; then
    echo "GitHub release $version already exists."
    exit 0
fi

pom_status=$(curl --silent --show-error --retry 3 --max-time 30 \
    --output /dev/null --write-out '%{http_code}' "$central_url/$artifact.pom")
case "$pom_status" in
    200) maven_status='Available on Maven Central.' ;;
    404)
        : "${CENTRAL_TOKEN_USERNAME:?Set the CENTRAL_TOKEN_USERNAME GitHub Actions secret}"
        : "${CENTRAL_TOKEN_PASSWORD:?Set the CENTRAL_TOKEN_PASSWORD GitHub Actions secret}"
        authorization=$(printf '%s:%s' "$CENTRAL_TOKEN_USERNAME" "$CENTRAL_TOKEN_PASSWORD" | base64 | tr -d '\n')
        if [[ ${GITHUB_ACTIONS:-} == true ]]; then
            printf '::add-mask::%s\n' "$authorization"
        fi

        bundle="$release_dir/central-bundle.zip"
        (cd "$staging_dir" && zip -qr "$bundle" "$artifact_path")
        deployment_id=$(printf 'header = "Authorization: Bearer %s"\n' "$authorization" |
            curl --config - --fail-with-body --silent --show-error --max-time 60 \
                --form "bundle=@$bundle;type=application/octet-stream" \
                "$publisher_url/upload?name=$artifact&publishingType=AUTOMATIC")
        if [[ ! "$deployment_id" =~ ^[0-9a-fA-F-]{36}$ ]]; then
            echo 'Sonatype did not return a deployment ID.' >&2
            exit 1
        fi
        echo "Sonatype deployment: $deployment_id"
        maven_status='Submitted to Maven Central. The artifact will appear after Sonatype finishes publishing.'
        ;;
    *) echo "Unexpected Maven Central HTTP status: $pom_status" >&2; exit 1 ;;
esac

notes_file="$release_dir/release-notes.md"
printf '%s\n\n[Maven Central artifacts](%s/)\n' "$maven_status" "$central_url" > "$notes_file"
if [[ "$draft" == true ]]; then
    printf '\n' >> "$notes_file"
    jq -r '.body // ""' <<< "$release" >> "$notes_file"
    gh release edit "$version" --repo "$GITHUB_REPOSITORY" --draft=false --latest --notes-file "$notes_file"
else
    previous_tag=$(git describe --tags --match '[0-9]*.[0-9]*.[0-9]*' --abbrev=0 HEAD^ 2>/dev/null || true)
    if [[ -n "$previous_tag" ]]; then
        {
            printf '\n## Changes\n\n'
            git log --no-merges --format='- %s (%h)' "$previous_tag..HEAD"
            printf '\n[Full diff](https://github.com/%s/compare/%s...%s)\n' \
                "$GITHUB_REPOSITORY" "$previous_tag" "$version"
        } >> "$notes_file"
    fi
    gh release create "$version" --repo "$GITHUB_REPOSITORY" --verify-tag \
        --latest --title "$version" --notes-file "$notes_file"
fi
