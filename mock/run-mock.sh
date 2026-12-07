#!/usr/bin/env bash
# 聊天域 mock 层往返联调：只编译纯 Java 类与签名桩，不启动真实 Minecraft 服务器或 BC 代理。
#
# 编译分三部分：
#   1. 生产类：relay 载荷、节点平面投递、旧通道名迁移、世界名文件、维度名解析；
#   2. 签名桩：mock/src/net 与 mock/src/com/dsmnh/mobile/chat/{HorizonChat,config/Config}.java，
#      只保证被测生产类可编译，Minecraft 侧行为不代表真实环境；
#   3. 用例：mock/src/com/dsmnh/mobile/chat/mock/MockRoundTrip.java。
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
  "$REPO/src/main/java/com/dsmnh/mobile/chat/chat/McText.java" \
  "$REPO/src/main/java/com/dsmnh/mobile/chat/chat/NameFile.java" \
  "$REPO/src/main/java/com/dsmnh/mobile/chat/chat/WorldNames.java" \
  "$REPO/src/main/java/com/dsmnh/mobile/chat/chat/VoltageInfo.java" \
  "$REPO/src/main/java/com/dsmnh/mobile/chat/chat/DimResolver.java" \
  $(find "$HERE/src" -name '*.java' | sort)

"$JAVA" -cp "$OUT/classes" com.dsmnh.mobile.chat.mock.MockRoundTrip
