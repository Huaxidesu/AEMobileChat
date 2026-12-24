package dev.dsmnh.horizon.chat.client.avatar;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import dev.dsmnh.horizon.chat.skin.api.SkinIdentity;
import dev.dsmnh.horizon.chat.skin.api.SkinResultState;
import dev.dsmnh.horizon.chat.skin.api.SkinSnapshot;

/** 一条客户端聊天行对应的全部头像槽位（发送者及正文中 @ 提及的在线玩家）。 */
public final class AvatarBinding {

    /** 单个头像槽位的身份、绘制位置与最近一次解析结果。 */
    public static final class Slot {
        final SkinIdentity identity;
        /** 该槽位在显示副本中的前缀（已含此前插入的留边空格），用于计算横坐标。 */
        final String prefixText;
        /** 头像在整条未折行文本中的可见字符偏移（不含 § 格式码）。 */
        final int visibleOffset;
        private volatile String textureHash;
        private volatile SkinResultState state;
        boolean requested;

        Slot(SkinIdentity identity, String prefixText) {
            this(identity, prefixText, 0);
        }

        Slot(SkinIdentity identity, String prefixText, int visibleOffset) {
            this.identity = identity;
            this.prefixText = prefixText == null ? "" : prefixText;
            this.visibleOffset = visibleOffset;
        }

        void apply(SkinSnapshot snapshot) {
            if (snapshot == null) return;
            state = snapshot.state;
            if (snapshot.state == SkinResultState.FOUND && snapshot.skin != null
                && snapshot.skin.skin != null) {
                textureHash = snapshot.skin.skin.contentHash;
            } else {
                textureHash = null;
            }
        }

        public String textureHash() {
            return textureHash;
        }

        public SkinResultState state() {
            return state;
        }

        public String prefixText() {
            return prefixText;
        }
    }

    private final List<Slot> slots;

    AvatarBinding(List<Slot> slots) {
        this.slots = Collections.unmodifiableList(new ArrayList<Slot>(slots));
    }

    public List<Slot> slots() {
        return slots;
    }
}
