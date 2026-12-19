#!/usr/bin/env bash
# Host integration test, NOT a substitute for installing on a real phone.
set -euo pipefail
cd "$(dirname "$0")/.."
export LC_ALL=C.UTF-8 TZ=UTC EGL_PLATFORM=surfaceless LIBGL_ALWAYS_SOFTWARE=1
if [[ -z ${JAVA_HOME:-} ]]; then
    JAVA_HOME=$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")
fi
work=build/smoke
if [[ ${1:-} == --playtest ]]; then work+=-playtest; fi
rm -rf "$work"
mkdir -p "$work"
python3 tools/prepare.py "$work/gen" "$@"
def=()
extra=()
if [[ ${1:-} == --playtest ]]; then
    def=(-DPLAYTEST); extra=(native/custom.c)
    "${CC:-cc}" -std=c11 -O1 -Wall -Wextra -Werror -Inative -I"$work/gen" \
        tests/custom_playtest.c native/custom.c -o "$work/custom-playtest-test"
    "$work/custom-playtest-test"
fi
"${CC:-cc}" -std=c11 -O1 -D_POSIX_C_SOURCE=200809L -fPIC -shared "${def[@]}" -Inative -I"$work/gen" \
    -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/linux" \
    "$work/gen/game.c" native/{runtime,bridge}.c "${extra[@]}" tests/offscreen.c \
    -Wl,--no-undefined -Wl,--wrap=gettimeofday -Wl,--wrap=time -lGLESv1_CM -lEGL -lm \
    -o "$work/libaurum.so"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -d "$work" app/java/org/aurumblade/offline/{Engine,WebDav,SaveParts,LanLink}.java tests/{Smoke,WebDavTest,LanTest}.java
"$JAVA_HOME/bin/java" -cp "$work" org.aurumblade.offline.LanTest
"$JAVA_HOME/bin/java" -cp "$work" org.aurumblade.offline.WebDavTest

# Token format: frame count, x,y[,held frames] for a tap, @name for a PNG.
# New game > enter slot 1 > start > intro > tutorial battle > save in town.
# Launch a second JVM and use the actual Continue button to load the same save.
run() {
    local log="$folder/$1.log"
    shift
    if ! "$JAVA_HOME/bin/java" -Dfile.encoding=UTF-8 -Djava.awt.headless=true -Dverbose=true \
        -Dwidth="$width" -Djava.library.path="$work" -cp "$work" org.aurumblade.offline.Smoke \
        "$work/gen/assets" "$folder" "$@" >"$log" 2>&1; then
        tail -30 "$log" >&2
        exit 1
    fi
    grep -E '^(frame |Renderer:)' "$log"
}

for width in 480 568; do
    folder="$work/$width"
    mkdir -p "$folder"
    cx=$((width/2))
    menu=$((width-125))
    skip=$((width-32))
    attack=$((width-41))
    sequence=(139 @title "$cx,160" 3 @menu "$menu,85" 3 "$cx,90" 3 @hero
              "$((width-143)),285" 52 @intro)
    for i in {1..9}; do sequence+=("$skip,12" 14); done
    sequence+=("$cx,238" 17 @battle)
    if [[ ${1:-} == --playtest ]]; then
        # A separate run: 2P alone clears the three-enemy quest without
        # touching the provider's attack button or saving over a slot.
        run companion "${sequence[@]}" pad16 200
        grep -Fq '被诅咒的骷髅 ( 3/3 )' "$folder/companion.log"
        grep -Fq 'room: slot 1' "$folder/companion.log"
    fi
    for i in {1..50}; do sequence+=("$attack,278"); done
    sequence+=(15)
    for i in {1..8}; do sequence+=("$skip,12" 15); done
    run new "${sequence[@]}" @quest "$cx,227" 9 "$cx,227" 8 @town \
        "$((width-100)),12" 8 "$((cx-39)),228" 10 @saved 15 17,15 8 @inventory
    grep -Fq '快说，那女人在哪？' "$folder/new.log"
    grep -Fq '被诅咒的骷髅 ( 3/3 )' "$folder/new.log"
    grep -Fq '保存完毕' "$folder/new.log"
    [[ $(wc -c < "$folder/files/save0") == 18840 ]]
    run load 139 "$cx,160" 4 "$menu,135" 6 @slots "$cx,89" 60 @loaded companionMove 42,215,11 @walk \
        18,15 7 "$((cx-110)),75" 6 @stats mod
    grep -Fq 'asset res/mapData/mapData_3.dat' "$folder/load.log"
    grep -Fq '西蒙的房子' "$folder/load.log"
    grep -Fq 'LV 1' "$folder/load.log"
    grep -Fq '290/290' "$folder/load.log"
    echo "${width}x320: new game, combat, save, reload and character screen OK"
done
