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

pom_status=$(curl --silent --show-error --retry 3 --max-time 30 \
    --output /dev/null --write-out '%{http_code}' "$central_url/$artifact.pom")
case "$pom_status" in
    200) echo "Maven Central already serves $artifact; verifying the staged artifacts." ;;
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

        deployment_state=
        for ((attempt = 0; attempt < 60; attempt++)); do
            status=$(publisher --retry 3 --request POST "$publisher_url/status?id=$deployment_id")
            deployment_state=$(jq -er '.deploymentState' <<< "$status")
            case "$deployment_state" in
                PUBLISHED) break ;;
                FAILED)
                    jq -r '.errors // {}' <<< "$status" >&2
                    exit 1 ;;
                PENDING|VALIDATING|VALIDATED|PUBLISHING) sleep 15 ;;
                *) echo "Unexpected Sonatype status: $deployment_state" >&2; exit 1 ;;
            esac
        done
        if [[ "$deployment_state" != PUBLISHED ]]; then
            echo "Sonatype deployment $deployment_id is still $deployment_state." >&2
            exit 1
        fi
        ;;
    *) echo "Unexpected Maven Central HTTP status: $pom_status" >&2; exit 1 ;;
esac

for suffix in .jar .pom; do
    file="$artifact$suffix"
    curl --fail --silent --show-error --retry 8 --retry-all-errors --retry-delay 10 --max-time 30 \
        --output "$release_dir/$file" "$central_url/$file"
    if ! cmp -s "$staging_dir/$artifact_path/$file" "$release_dir/$file"; then
        echo "The Maven Central artifact differs from the tagged build: $file" >&2
        exit 1
    fi
done
