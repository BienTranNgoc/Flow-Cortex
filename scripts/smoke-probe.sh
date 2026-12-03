#!/usr/bin/env bash
#
# Compose smoke for the media engine. Against a running stack started with the
# `dev` profile (it seeds member1, admin1 and the "Check a video file" workflow):
#
#   SPRING_PROFILES_ACTIVE=dev docker compose up -d --wait
#   scripts/smoke-probe.sh
#
# Checks, in order:
#   - admin1 signs in through the second step (the dev profile enrols it in TOTP);
#   - a wrong byte count on the presigned PUT is refused with 403 (the
#     content-length is signed);
#   - a 1-second clip, generated inside the worker image, uploaded from this host
#     and checked by "Check a video file", ends `completed` with videoCodec h264;
#   - its technical details download answers 200 as an attachment named
#     video-details.json;
#   - the admin Runs list shows that run;
#   - a text file uploaded as .mp4 ends with the step error `probe_failed`;
#   - only with FLOWCORTEX_PRODUCT_VIDEO_ENABLED=true (set it for the stack too):
#     two PNGs generated in the worker image start a Product Video run, the script
#     the provider worker writes is approved like a reviewer would, the media worker
#     renders, the run ends `completed` and its video.mp4 downloads as 480x854 h264
#     with an audio track.
# Needs no internet. Exits non-zero on the first miss.
#
# The upload URL is signed for the host the browser reaches (localhost:9000),
# so the PUT and the download run here, not inside a container.
# `docker compose` honours COMPOSE_FILE, COMPOSE_ENV_FILES and COMPOSE_PROJECT_NAME
# as usual. Env: API_URL (default http://localhost:8080), POLL_SECONDS (default 120),
# FLOWCORTEX_PRODUCT_VIDEO_ENABLED (default false), ADMIN_TOTP_SECRET (the base32 secret
# the dev profile gives admin1, default JBSWY3DPEHPK3PXP). Needs bash, curl, jq, python3
# and docker.

set -euo pipefail

API_URL="${API_URL:-http://localhost:8080}"
POLL_SECONDS="${POLL_SECONDS:-120}"
PRODUCT_VIDEO="${FLOWCORTEX_PRODUCT_VIDEO_ENABLED:-false}"
ADMIN_TOTP_SECRET="${ADMIN_TOTP_SECRET:-JBSWY3DPEHPK3PXP}"
PRODUCT_VIDEO_MC="${FLOWCORTEX_PRODUCT_VIDEO_MC_ENABLED:-false}"
WORKFLOW_NAME="Check a video file"
HTTP_CODE_FMT='%{http_code}'

cd "$(dirname "$0")/.."
work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT

pass() { echo "PASS  $*"; }
fail() { echo "FAIL  $*" >&2; exit 1; }

# The six-digit TOTP code (RFC 6238, SHA-1, 30 s step) of a base32 secret at this moment.
totp_code() {
  python3 -c 'import base64, hmac, struct, sys, time
secret = sys.argv[1].upper()
key = base64.b32decode(secret + "=" * (-len(secret) % 8))
digest = hmac.new(key, struct.pack(">Q", int(time.time()) // 30), "sha1").digest()
offset = digest[-1] & 15
print("%06d" % ((struct.unpack(">I", digest[offset:offset + 4])[0] & 0x7FFFFFFF) % 1000000))' "$1"
}

# Prints the access token. An account with TOTP on answers 202 with a challenge
# cookie: the code from the third argument's secret goes back to the completion
# route with that cookie as an explicit header, because a Secure cookie over
# http://localhost depends on a cookie jar's behaviour.
login() {
  local email=$1 password=$2 secret=${3:-} status challenge
  status="$(curl -sS -D "$work/login-headers" -o "$work/login-body" -w "$HTTP_CODE_FMT" \
    -H 'Content-Type: application/json' \
    -d "$(jq -n --arg e "$email" --arg p "$password" '{email: $e, password: $p}')" \
    "$API_URL/api/v1/auth/login")" || return 1
  if [[ "$status" == 202 ]]; then
    [[ -n "$secret" ]] || { echo "login of $email asks for a code and no TOTP secret was given" >&2; return 1; }
    challenge="$(tr -d '\r' <"$work/login-headers" \
      | sed -n 's/^[Ss]et-[Cc]ookie: totp_challenge=\([^;]*\).*/\1/p')"
    [[ -n "$challenge" ]] || { echo "login of $email answered 202 without a totp_challenge cookie" >&2; return 1; }
    status="$(curl -sS -o "$work/login-body" -w "$HTTP_CODE_FMT" \
      -H 'Content-Type: application/json' -H "Cookie: totp_challenge=$challenge" \
      -d "$(jq -n --arg c "$(totp_code "$secret")" '{code: $c}')" \
      "$API_URL/api/v1/auth/login/totp")" || return 1
  fi
  if [[ "$status" != 200 ]]; then
    echo "login of $email answered $status: $(cat "$work/login-body")" >&2
    return 1
  fi
  jq -er .accessToken "$work/login-body"
}

# GET or POST (with a JSON body) as the given token; prints the response body.
api() {
  local token=$1 path=$2 body=${3:-}
  if [[ -n "$body" ]]; then
    curl -sS --fail-with-body -H "Authorization: Bearer $token" \
      -H 'Content-Type: application/json' -d "$body" "$API_URL$path"
  else
    curl -sS --fail-with-body -H "Authorization: Bearer $token" "$API_URL$path"
  fi
}

# Requests an upload grant for a file name and a declared size; prints the grant.
grant() {
  local name=$1 size=$2
  api "$member" /api/v1/uploads "$(jq -n --arg n "$name" --argjson s "$size" '{fileName: $n, size: $s}')"
}

# PUTs a file to a grant's URL; prints the HTTP status.
put() {
  local file=$1 url=$2 mime=${3:-video/mp4}
  curl -sS -o "$work/put-body" -w "$HTTP_CODE_FMT" -T "$file" -H "Content-Type: $mime" "$url"
}

# Uploads a file and starts the workflow on it; prints the run id.
start_run() {
  local file=$1 name=$2 g code
  g="$(grant "$name" "$(stat -c %s "$file")")" || fail "upload grant for $name"
  code="$(put "$file" "$(jq -er .url <<<"$g")")"
  [[ "$code" == 200 ]] || fail "PUT $name answered $code: $(cat "$work/put-body")"
  api "$member" "/api/v1/workflows/$workflow/runs" \
    "$(jq -n --arg u "$(jq -er .uploadId <<<"$g")" --arg n "$name" '{uploadId: $u, originalName: $n}')" \
    | jq -er .id
}

# Polls a run every 2 s until its status is none of the given ones (default
# `running`); prints the run.
await_run() {
  local run=$1 deadline=$((SECONDS + POLL_SECONDS)) body status
  shift
  local waiting=("${@:-running}")
  while :; do
    body="$(api "$member" "/api/v1/runs/$run")" || fail "GET run $run"
    status="$(jq -r .status <<<"$body")"
    if [[ " ${waiting[*]} " != *" $status "* ]]; then
      echo "$body"
      return
    fi
    ((SECONDS < deadline)) || fail "run $run still $status after ${POLL_SECONDS} s: $(jq -c '[.steps[] | {status, pickedUpAt, errorCode}]' <<<"$body")"
    sleep 2
  done
}

member="$(login member1@flowcortex.dev 'MemberPass123!')" || fail "member1 login (is the dev profile on?)"
admin="$(login admin1@flowcortex.dev 'AdminPass123!' "$ADMIN_TOTP_SECRET")" || fail "admin1 login"
workflow="$(api "$member" /api/v1/workflows \
  | jq -er --arg n "$WORKFLOW_NAME" 'first(.[] | select(.name == $n) | .id)')" \
  || fail "workflow \"$WORKFLOW_NAME\" not listed for member1"
pass "member1 signed in; \"$WORKFLOW_NAME\" is $workflow"

docker compose exec -T worker ffmpeg -y -v error \
  -f lavfi -i testsrc=duration=1:size=320x240:rate=25 -f lavfi -i sine=duration=1 \
  -c:v libx264 -pix_fmt yuv420p -c:a aac -shortest /tmp/clip.mp4 \
  || fail "clip generation in the worker container"
docker compose cp worker:/tmp/clip.mp4 "$work/clip.mp4" >"$work/cp.log" 2>&1 \
  || { cat "$work/cp.log" >&2; fail "copy the clip out of the worker"; }
pass "clip generated in the worker image ($(stat -c %s "$work/clip.mp4") bytes)"

g="$(grant short.mp4 "$(($(stat -c %s "$work/clip.mp4") + 1))")" || fail "upload grant for the size check"
code="$(put "$work/clip.mp4" "$(jq -er .url <<<"$g")")"
[[ "$code" == 403 ]] || fail "PUT with a wrong byte count answered $code, expected 403"
pass "PUT with a wrong byte count refused (403)"

run="$(start_run "$work/clip.mp4" clip.mp4)" || fail "start a run on the clip"
body="$(await_run "$run")"
probe_step="$(jq -c '.steps[0]' <<<"$body")"
audio_step="$(jq -c '.steps[1]' <<<"$body")"

[[ "$(jq -r .status <<<"$body")" == completed ]] \
  || fail "clip run $run did not complete: $(jq -c '{status, errorMessage}' <<<"$body")"
[[ "$(jq -r .status <<<"$probe_step")" == completed ]] \
  || fail "probe step did not complete: $probe_step"
[[ "$(jq -r .status <<<"$audio_step")" == completed ]] \
  || fail "extract audio step did not complete: $audio_step"

codec="$(jq -r '.output | if type == "string" then fromjson else . end | .videoCodec' <<<"$probe_step")"
[[ "$codec" == h264 ]] || fail "clip run $run: videoCodec is '$codec', expected h264"
pass "clip run $run completed, videoCodec h264"

url="$(api "$member" "/api/v1/runs/$run/steps/1/outputs/video-details.json/url" | jq -er .url)" \
  || fail "download URL for video-details.json"
code="$(curl -sS -D "$work/headers" -o "$work/video-details.json" -w "$HTTP_CODE_FMT" "$url")"
[[ "$code" == 200 ]] || fail "technical details download answered $code"
disposition="$(tr -d '\r' <"$work/headers" | awk 'tolower($1) == "content-disposition:" { sub(/^[^:]*: */, ""); print }')"
[[ "$disposition" == 'attachment; filename="video-details.json"' ]] \
  || fail "technical details content-disposition is '$disposition'"
jq -e . "$work/video-details.json" >/dev/null || fail "video-details.json is not JSON"
pass "technical details downloaded (200, $disposition)"

url="$(api "$member" "/api/v1/runs/$run/steps/2/outputs/source-audio.wav/url" | jq -er .url)" \
  || fail "download URL for source-audio.wav"
code="$(curl -sS -D "$work/audio-headers" -o "$work/source-audio.wav" -w "$HTTP_CODE_FMT" "$url")"
[[ "$code" == 200 ]] || fail "audio download answered $code"

docker compose cp "$work/source-audio.wav" worker:/tmp/source-audio.wav >/dev/null
audio="$(docker compose exec -T worker ffprobe -v error -select_streams a:0 \
  -show_entries stream=codec_name,sample_rate,channels -of json /tmp/source-audio.wav)"
jq -e '.streams[0] | .codec_name == "pcm_s16le"
  and .sample_rate == "16000"
  and .channels == 1' <<<"$audio" >/dev/null \
  || fail "source-audio.wav is not mono 16 kHz pcm_s16le: $audio"
pass "source audio downloaded and verified"

api "$admin" "/api/v1/admin/runs?size=100" | jq -e --arg r "$run" 'any(.items[]; .id == $r)' >/dev/null \
  || fail "admin Runs list does not show run $run"
pass "admin Runs list shows run $run"

printf 'not a video' >"$work/bad.mp4"
g="$(grant bad.mp4 "$(stat -c %s "$work/bad.mp4")")" || fail "upload grant for bad.mp4"
code="$(put "$work/bad.mp4" "$(jq -er .url <<<"$g")")"
[[ "$code" == 200 ]] || fail "PUT bad.mp4 answered $code: $(cat "$work/put-body")"
code="$(curl -sS -o "$work/start-body" -w "$HTTP_CODE_FMT" -H "Authorization: Bearer $member" \
  -H 'Content-Type: application/json' \
  -d "$(jq -n --arg u "$(jq -er .uploadId <<<"$g")" '{uploadId: $u, originalName: "bad.mp4"}')" \
  "$API_URL/api/v1/workflows/$workflow/runs")"
reason="$(jq -r '.errors.uploadId // empty' "$work/start-body")"
[[ "$code" == 400 && "$reason" == "This file isn't a valid video file."* ]] \
  || fail "starting a run on a text file renamed .mp4 answered $code: $(cat "$work/start-body")"
pass "text file renamed .mp4 refused at run start (400)"

if [[ "$PRODUCT_VIDEO" != true ]]; then
  echo "SKIP  Product Video (FLOWCORTEX_PRODUCT_VIDEO_ENABLED is not true)"
  echo "smoke-probe: all checks passed"
  exit 0
fi

docker compose exec -T worker ffmpeg -y -v error -f lavfi -i "testsrc=size=360x640" \
  -frames:v 1 /tmp/product.png || fail "product image generation in the worker container"
docker compose cp worker:/tmp/product.png "$work/product.png" >"$work/cp.log" 2>&1 \
  || { cat "$work/cp.log" >&2; fail "copy the product image out of the worker"; }
g="$(grant product.png "$(stat -c %s "$work/product.png")")" || fail "upload grant for the product image"
code="$(put "$work/product.png" "$(jq -er .url <<<"$g")" image/png)"
[[ "$code" == 200 ]] || fail "PUT product image answered $code: $(cat "$work/put-body")"
upload="$(jq -er .uploadId <<<"$g")"
pass "product image generated in the worker image and uploaded"

run="$(api "$member" /api/v1/product-videos/runs "$(jq -n --arg upload "$upload" '{
    productName: "Smoke bottle", description: "Keeps drinks cold all day.", cta: "Order today",
    uploadIds: [$upload], video: {aspectRatio: "9:16"}}')" \
  | jq -er .id)" || fail "start a Product Video run"
body="$(await_run "$run")"
[[ "$(jq -r .status <<<"$body")" == waiting_approval ]] \
  || fail "Product Video run $run did not stop for script review: $(jq -c '{status, errorMessage, steps: [.steps[] | {status, errorCode}]}' <<<"$body")"
pass "Product Video run $run: the provider worker wrote a script, waiting for review"

review="$(api "$member" "/api/v1/runs/$run/review-tasks" | jq -ec '.[0]')" || fail "review task of run $run"
api "$member" "/api/v1/review-tasks/$(jq -r .id <<<"$review")/approve" \
  "$(jq -c '{revisionId: .currentRevisionId, expectedVersion: .version}' <<<"$review")" >/dev/null \
  || fail "approve the script of run $run"
# The approval resumes the run after its own commit, so the run can still read
# waiting_approval for a moment.
body="$(await_run "$run" running waiting_approval)"
[[ "$(jq -r .status <<<"$body")" == completed ]] \
  || fail "Product Video run $run did not complete: $(jq -c '{status, errorMessage, steps: [.steps[] | {status, errorCode}]}' <<<"$body")"
jq -e 'all(.steps[]; .status == "completed")' <<<"$body" >/dev/null \
  || fail "Product Video run $run completed with a step not completed: $(jq -c '[.steps[] | .status]' <<<"$body")"
pass "Product Video run $run approved, spoken and rendered: completed"

render_step="$(jq -er '.steps[] | select(.type == "render_video") | .stepOrder' <<<"$body")" \
  || fail "find render_video stepOrder in Product Video run $run"
url="$(api "$member" "/api/v1/runs/$run/steps/$render_step/outputs/video.mp4/url" | jq -er .url)" \
  || fail "download URL for video.mp4"
code="$(curl -sS -o "$work/video.mp4" -w "$HTTP_CODE_FMT" "$url")"
[[ "$code" == 200 && -s "$work/video.mp4" ]] || fail "video.mp4 download answered $code"
docker compose cp "$work/video.mp4" worker:/tmp/product-video.mp4 >/dev/null
video="$(docker compose exec -T worker ffprobe -v error \
  -show_entries stream=codec_type,codec_name,width,height -of json /tmp/product-video.mp4)"
jq -e 'any(.streams[]; .codec_type == "video" and .codec_name == "h264" and .width == 480 and .height == 854)
  and any(.streams[]; .codec_type == "audio")' <<<"$video" >/dev/null \
  || fail "video.mp4 is not a 480x854 h264 video with audio: $(jq -c . <<<"$video")"
pass "Product Video video.mp4 downloaded and verified"

if [[ "$PRODUCT_VIDEO_MC" != true ]]; then
  echo "SKIP  Product Video MC (FLOWCORTEX_PRODUCT_VIDEO_MC_ENABLED is not true)"
  echo "smoke-probe: all checks passed"
  exit 0
fi

templates="$(api "$member" /api/v1/product-videos/templates)" || fail "GET /api/v1/product-videos/templates"
jq -e 'any(.templates[]; .id == "mc-v1" and .available == true)
  and (.mcPresets | length >= 3)
  and (.backgroundPresets | length >= 4)' <<<"$templates" >/dev/null \
  || fail "templates catalog missing available mc-v1 or presets: $templates"
pass "Product Video templates catalog lists mc-v1 (available) and presets"

for preset_path in /api/v1/product-videos/presets/mc/mc-nu-tre /api/v1/product-videos/presets/backgrounds/bg-studio-minimal; do
  code="$(curl -sS -o "$work/preset.jpg" -w "$HTTP_CODE_FMT" -H "Authorization: Bearer $member" "$API_URL$preset_path")"
  [[ "$code" == 200 && -s "$work/preset.jpg" ]] || fail "GET $preset_path answered $code"
done
pass "Built-in MC & background preset images served (200)"

mc_run="$(api "$member" /api/v1/product-videos/runs "$(jq -n --arg upload "$upload" '{
    productName: "Smoke MC watch", description: "Minimalist steel watch with sapphire glass.",
    cta: "Order now", uploadIds: [$upload], templateId: "mc-v1", voiceGender: "female",
    mcPresetId: "mc-nu-tre", backgroundPresetId: "bg-studio-minimal", video: {aspectRatio: "9:16"}}')" \
  | jq -er .id)" || fail "start an MC Product Video run"
body="$(await_run "$mc_run")"
[[ "$(jq -r .status <<<"$body")" == waiting_approval ]] \
  || fail "MC run $mc_run did not pause at Checkpoint 1: $(jq -c '{status, errorMessage}' <<<"$body")"
pass "MC run $mc_run paused at Checkpoint 1 (script review)"

cp1="$(api "$member" "/api/v1/runs/$mc_run/review-tasks" | jq -ec 'first(.[] | select(.status == "pending"))')" \
  || fail "Checkpoint 1 task of MC run $mc_run"
cp1_id="$(jq -r .id <<<"$cp1")"
api "$member" "/api/v1/review-tasks/$cp1_id/approve" \
  "$(jq -c '{revisionId: .currentRevisionId, expectedVersion: .version}' <<<"$cp1")" >/dev/null \
  || fail "approve Checkpoint 1 of MC run $mc_run"

cp2=""
cp2_deadline=$((SECONDS + POLL_SECONDS))
while :; do
  body="$(api "$member" "/api/v1/runs/$mc_run")" || fail "GET MC run $mc_run"
  status="$(jq -r .status <<<"$body")"
  if [[ "$status" == completed || "$status" == failed || "$status" == error || "$status" == cancelled ]]; then
    fail "MC run $mc_run ended with $status before Checkpoint 2: $(jq -c '{status, errorMessage, steps: [.steps[] | {order: .stepOrder, type, status, errorCode}]}' <<<"$body")"
  fi
  cp2="$(api "$member" "/api/v1/runs/$mc_run/review-tasks" \
    | jq -c --arg cp1 "$cp1_id" 'first(.[] | select(.status == "pending" and .id != $cp1)) // empty')"
  if [[ -n "$cp2" ]]; then
    break
  fi
  ((SECONDS < cp2_deadline)) || fail "MC run $mc_run did not reach Checkpoint 2 after ${POLL_SECONDS}s: $(jq -c '{status, steps: [.steps[] | {order: .stepOrder, status}]}' <<<"$body")"
  sleep 2
done
pass "MC run $mc_run paused at Checkpoint 2 (keyframe review)"

api "$member" "/api/v1/review-tasks/$(jq -r .id <<<"$cp2")/approve" '{}' >/dev/null \
  || fail "approve Checkpoint 2 of MC run $mc_run"

mc_body="$(await_run "$mc_run" running waiting_approval)"
[[ "$(jq -r .status <<<"$mc_body")" == completed ]] \
  || fail "MC run $mc_run did not complete: $(jq -c '{status, errorMessage, steps: [.steps[] | {order: .stepOrder, type, status, errorCode}]}' <<<"$mc_body")"
jq -e '(.steps | length == 10) and all(.steps[]; .status == "completed")' <<<"$mc_body" >/dev/null \
  || fail "MC run $mc_run did not complete all 10 steps"
pass "MC run $mc_run completed all 10 steps"

redo_run="$(api "$member" "/api/v1/product-videos/runs/$mc_run/redo" \
  '{"redoSteps":[8],"sceneNote":"Slow macro pan","acknowledgeCost":true}' | jq -er .id)" \
  || fail "selective redo on MC run $mc_run"
redo_body="$(await_run "$redo_run")"
[[ "$(jq -r .status <<<"$redo_body")" == completed ]] \
  || fail "MC redo run $redo_run did not complete: $(jq -c '{status, errorMessage}' <<<"$redo_body")"
jq -ne --argjson src "$mc_body" --argjson redo "$redo_body" '
  ($src.steps | INDEX(.stepOrder | tostring)) as $s |
  ($redo.steps | length == 10) and
  all($redo.steps[]; .status == "completed") and
  all($redo.steps[];
    if (.stepOrder == 8 or .stepOrder == 10) then
      (.finishedAt != $s[.stepOrder | tostring].finishedAt)
    else
      (.startedAt == $s[.stepOrder | tostring].startedAt
        and .finishedAt == $s[.stepOrder | tostring].finishedAt)
    end
  )' >/dev/null \
  || fail "MC redo run $redo_run did not selectively reuse steps 1..7 & 9 and re-run steps 8 & 10"
pass "MC selective scene redo run $redo_run completed (reused steps 1..7 & 9, re-ran 8 & 10)"

echo "smoke-probe: all checks passed"
