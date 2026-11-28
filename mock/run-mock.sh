#!/usr/bin/env bash
# 聊天域 mock 层往返联调：只编译纯 Java 类，不启动真实 Minecraft 服务器或 BC 代理。
set -euo pipefail

HERE="$(cd "$(dirname "$0")" && pwd)"
REPO="$(cd "$HERE/.." && pwd)"
WORKSPACE="$(cd "$REPO/.." && pwd)"
OUT="$WORKSPACE/tmp/horizonchat-mock"
JAVA_HOME="${JAVA_HOME:-D:/Library/DevelopmentKit/Java/Zulu/zulu8}"
JAVAC="$JAVA_HOME/bin/javac"
JAVA="$JAVA_HOME/bin/java"

mkdir -p "$OUT/classes"
"$JAVAC" -encoding UTF-8 -source 8 -target 8 -d "$OUT/classes" \
  "$REPO/src/main/java/com/dsmnh/mobile/chat/relay/RelayMessage.java" \
  "$REPO/src/main/java/com/dsmnh/mobile/chat/relay/ChatSink.java" \
  "$REPO/src/main/java/com/dsmnh/mobile/chat/relay/HorizonNodeChatSink.java" \
  "$REPO/src/main/java/com/dsmnh/mobile/chat/config/ChannelMigration.java" \
  "$REPO/src/main/java/com/dsmnh/mobile/chat/config/Yaml.java" \
  "$REPO/src/main/java/com/dsmnh/mobile/chat/chat/WorldNameTable.java" \
  "$HERE/src/com/dsmnh/mobile/chat/mock/MockRoundTrip.java"

"$JAVA" -cp "$OUT/classes" com.dsmnh.mobile.chat.mock.MockRoundTrip
