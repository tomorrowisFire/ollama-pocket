#!/bin/bash
set -euo pipefail
src="$1"; out="$2"; apk="$3"; a=(adb -s emulator-5554)
qa=dot.qa.offlinetts
mkdir -p "$(dirname "$out")"
tmp="$(mktemp -d "$RUNNER_TEMP/tts-witness.XXXXXX")"
installed=0
cleanup() {
  if ((installed)); then "${a[@]}" uninstall "$qa" >/dev/null || true; fi
  rm -f "$tmp/known.wav" "$tmp/stock-base.apk"
  rmdir "$tmp" || true
}
trap cleanup EXIT
read_pref(){ "${a[@]}" shell settings get global "$1" |tr -d '\r'; }
offline(){ [[ "$(read_pref airplane_mode_on)/$(read_pref wifi_on)/$(read_pref mobile_data)" == "1/0/0" ]]; }
hold(){ printf '{"status":"NOT_RUN","reason":"%s","scope":"system synthesis control only; no OnHand APK or speaker playback"}\n' "$1" >"$out"; exit 0; }
offline || hold guest_not_offline
[[ "$("${a[@]}" shell getprop ro.build.version.sdk |tr -d '\r')" == 35 ]] || hold wrong_guest
if "${a[@]}" shell pm path "$qa" |grep -q '^package:'; then hold preexisting_companion; fi
pkgpaths=$("${a[@]}" shell pm path com.google.android.tts |tr -d '\r')
basepath=$(printf '%s\n' "$pkgpaths" |grep -Em1 '^package:/(system|product|system_ext)/[-a-zA-Z0-9_./]+\.apk$' || true)
[[ -n "$basepath" ]] || hold stock_engine_not_found
[[ "$(printf '%s\n' "$pkgpaths" |grep -vc '^package:/\(system\|product\|system_ext\)/[-a-zA-Z0-9_./]\+\.apk$') " == "0 " ]] || hold stock_engine_scope_invalid
"${a[@]}" pull "${basepath#package:}" "$tmp/stock-base.apk" >/dev/null || hold stock_read_unavailable
apksigner verify "$tmp/stock-base.apk" >/dev/null || hold stock_signature_not_verified
stock_hash=$(sha256sum "$tmp/stock-base.apk"|cut -d' ' -f1)
"${a[@]}" install "$apk" |grep -Fx Success || hold companion_not_installed
installed=1
"${a[@]}" shell am start -W -n "$qa/.VoiceControl" |grep -E '^Status: ok' || hold companion_not_launched
state=""
pid_seen=0
read_failure=0
file_missing=0
for _ in $(seq 1 25); do
  if [[ "$("${a[@]}" shell pidof "$qa" |tr -d '\r')" =~ ^[0-9]+$ ]]; then pid_seen=1; fi
  # Readiness is an exit code for the bounded run-as path, never exec-out stderr.
  if ! "${a[@]}" shell run-as "$qa" test -s files/result.txt >/dev/null 2>&1; then
    file_missing=1
    sleep 1
    continue
  fi
  if ! output=$("${a[@]}" shell run-as "$qa" cat files/result.txt 2>/dev/null); then
    read_failure=1
    sleep 1
    continue
  fi
  candidate=$(printf '%s' "$output"|tr -d '\r')
  if [[ "$candidate" =~ ^DOTQA_TTS_1:([A-Z0-9_]{10,48})$ ]]; then
    state="${BASH_REMATCH[1]}"
    break
  fi
  hold callback_protocol_invalid
done
case "$state" in
 CALLBACK_READY_CHECK_WAV) ;;
 "" ) if (( !pid_seen )); then hold started_guest_app_process_not_witnessed
      elif ((read_failure)); then hold callback_file_read_failed
      elif ((file_missing)); then hold callback_file_not_created
      else hold callback_receipt_unavailable; fi;;
 NOT_OFFLINE|NO_TRUSTED_STOCK_ENGINE|ENGINE_NOT_READY|NO_INSTALLED_LOCAL_EN_VOICE|NO_COMPLETION_WITHIN_15S|SYNTHESIS_ERROR|CALLBACK_SCOPE_INVALID|SYNTHESIS_NOT_QUEUED) hold "$state";;
 *) hold callback_value_not_allowlisted;;
esac
offline || hold guest_offline_not_reconfirmed
# The file is temporary, fixed synthetic input only. Cap before pulling any bytes.
size=$("${a[@]}" exec-out run-as "$qa" stat -c %s files/known.wav 2>/dev/null |tr -d '\r\n' || true)
[[ "$size" =~ ^[0-9]{2,7}$ ]] && (( size <= 4194304 )) || hold control_wav_not_bounded
"${a[@]}" exec-out run-as "$qa" cat files/known.wav >"$tmp/known.wav" || hold control_wav_unavailable
[[ "$(stat -c %s "$tmp/known.wav")" == "$size" ]] || hold control_wav_incomplete
synth=$(python "$src/wave_witness.py" "$tmp/known.wav") || hold control_wav_not_verified
python - "$out" "$stock_hash" "$synth" <<'PY'
import sys,json
from pathlib import Path
Path(sys.argv[1]).write_text(json.dumps(dict(status="FIXED_SYNTHETIC_PCM_OBSERVED", stock_sha256=sys.argv[2],
    offline=True, pcm=json.loads(sys.argv[3]), scope="system synthesis control only; no OnHand APK or speaker playback"),indent=2)+"\n")
PY
