set shell := ["bash", "-cu"]

default:
    @just --list

build:
    ./gradlew :app:assembleRelease

debug:
    ./gradlew :app:assembleDebug

test:
    ./gradlew :app:testDebugUnitTest

lint:
    ./gradlew :app:lintRelease

check:
    ./gradlew :app:testDebugUnitTest :app:lintRelease

clean:
    ./gradlew clean

apk:
    @ls -lh app/build/outputs/apk/release/app-release.apk
