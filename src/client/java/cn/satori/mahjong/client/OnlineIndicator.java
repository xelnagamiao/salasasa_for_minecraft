package cn.satori.mahjong.client;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;

/** The standard Minecraft network sprite, usable in both GUI and block-entity text. */
final class OnlineIndicator {
  static final Component ICON =
      Component.literal("\ue000")
          .withStyle(
              style ->
                  style.withFont(
                      new FontDescription.Resource(
                          Identifier.fromNamespaceAndPath("salasasa_for_minecraft", "online"))));

  static boolean publicRoom(String serverLabel) {
    return serverLabel.startsWith("远程联机房间")
        || serverLabel.startsWith("在线房间 · ")
        || serverLabel.startsWith("◎ 实时观战 · 在线房间 · ");
  }

  static Component tableLine(String line, boolean online) {
    return online
        ? Component.empty().append(ICON).append(" ").append(line)
        : Component.literal(line);
  }

  private OnlineIndicator() {}
}
