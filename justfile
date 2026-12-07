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

# 两条「不能进公开仓」的 grep（scripts/self-check.sh 是唯一实现，git hook 也用同一份）
self-check:
    @bash scripts/self-check.sh

# 提交前全量：自查 + 单测 + lint（等价于 ci.yml 在 push 上跑的东西）
audit: self-check check

# 装 git hook：pre-commit 跑自查，pre-push 跑全量
hooks:
    @git config core.hooksPath .githooks
    @echo "✓ core.hooksPath = .githooks"
