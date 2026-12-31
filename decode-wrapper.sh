#!/bin/sh
# gradle-wrapper.jar 以 base64 文本形式随仓库发布，编译前先解码
set -e
cd "$(dirname "$0")"
base64 -d gradle/wrapper/gradle-wrapper.jar.b64 > gradle/wrapper/gradle-wrapper.jar
echo "gradle-wrapper.jar 已解码，可以 ./gradlew :app:assembleRelease"
