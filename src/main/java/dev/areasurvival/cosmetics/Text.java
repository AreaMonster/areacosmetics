package dev.areasurvival.cosmetics;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.command.CommandSender;

final class Text {
    private static final MiniMessage MM = MiniMessage.miniMessage();
    private static final String PREFIX = "<#8fd6a6>✦</#8fd6a6> <gray>";

    private Text() {}

    static Component mm(String s, TagResolver... r) { return MM.deserialize(s, r); }

    /** For item names and lore, which are italic by default. */
    static Component item(String s) { return mm(s).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE); }

    static void send(CommandSender to, String s, TagResolver... r) { to.sendMessage(mm(PREFIX + s, r)); }

    /** @param buy command that opens the "buy with coins" window, or null */
    static void sendLink(CommandSender to, String s, String url, String buy) {
        Component c = mm(PREFIX + s);
        if (url != null && !url.isBlank()) c = c.append(mm(" <#ffc23d><u>Open the shop</u>").clickEvent(ClickEvent.openUrl(url)));
        if (buy != null) c = c.append(mm(" <#8fd6a6><u>Buy it with coins</u>").clickEvent(ClickEvent.runCommand(buy)));
        to.sendMessage(c);
    }
}
