#!/usr/bin/env bash
set -euo pipefail
tools="$ANDROID_HOME/build-tools/36.0.0"
mkdir -p packages dist
printf 'Hand Free · build %s\nTemporary CI signature. Not production signed.\n' "$GITHUB_SHA" > packages/BUILD.txt
for variant in legacy modern; do
    floor=26
    family=android8-12
    code=50
    if [[ $variant == modern ]]; then
        floor=33
        family=android13plus
        code=51
    fi
    test_apks=(app/build/outputs/apk/androidTest/"$variant"/debug/*.apk)
    [[ ${#test_apks[@]} == 1 && -f ${test_apks[0]} ]]
    cp "${test_apks[0]}" "dist/$variant-test.apk"
    for abi in arm64-v8a armeabi-v7a x86_64 x86; do
        device=phone
        if [[ $abi == x86* ]]; then device=emulator; fi
        for mode in debug release; do
            apk="app/build/outputs/apk/$variant/$mode/app-$variant-$abi-$mode.apk"
            if ! [[ -f $apk ]]; then
                # AGP can order the filters differently. Resolve by the exact ABI in output metadata.
                folder="app/build/outputs/apk/$variant/$mode"
                file=$(jq -er --arg abi "$abi" '[.elements[] | select(.filters == [{"filterType":"ABI","value":$abi}]) | .outputFile] | if length==1 then .[0] else error("ABI output missing or ambiguous") end' "$folder/output-metadata.json")
                apk="$folder/$file"
            fi
            badging=$("$tools/aapt" dump badging "$apk")
            grep -Fq "package: name='com.handfree.app' versionCode='$code'" <<< "$badging"
            grep -Fqx "sdkVersion:'$floor'" <<< "$badging"
            grep -Fqx "targetSdkVersion:'37'" <<< "$badging"
            native=$(unzip -Z1 "$apk" | awk -F/ '/^lib\/.*\.so$/ {print $2}' | sort -u)
            [[ $native == "$abi" ]]
            unzip -Z1 "$apk" | grep -Fx "lib/$abi/libsherpa-onnx-jni.so"
            cert=$("$tools/apksigner" verify --verbose --print-certs "$apk")
            sha=$(grep -m1 'certificate SHA-256 digest:' <<< "$cert")
            [[ ${signer:-$sha} == "$sha" ]]
            signer=$sha
            if [[ $mode == release ]]; then
                if grep -q '^application-debuggable' <<< "$badging"; then exit 1; fi
                name="hand-free-0.5.0-$family-$device-$abi-release-ci.apk"
                cp "$apk" "packages/$name"
                echo "$name  minSdk=$floor  targetSdk=37  versionCode=$code  native=$native" | tee -a packages/BUILD.txt
            fi
            if [[ $abi == x86* ]]; then cp "$apk" "dist/$variant-$abi-$mode.apk"; fi
        done
    done
done
grep -E 'certificate SHA-(1|256) digest:' <<< "$cert" | tee -a packages/BUILD.txt
for folder in dist packages; do
    (cd "$folder" && sha256sum *.apk | tee SHA256SUMS.txt)
done
