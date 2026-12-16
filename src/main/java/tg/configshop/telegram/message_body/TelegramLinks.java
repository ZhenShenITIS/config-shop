package tg.configshop.telegram.message_body;

import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.CopyTextButton;
import org.telegram.telegrambots.meta.api.objects.replykeyboard.buttons.InlineKeyboardButton;
import tg.configshop.util.StringUtil;

import java.util.Optional;

public final class TelegramLinks {
    private TelegramLinks() {}

    public static String anchor(String url) {
        String escaped = StringUtil.getSafeHtmlString(url);
        return "<a href=\"" + escaped + "\">" + escaped + "</a>";
    }

    public static String codeBlock(String url) {
        return "<pre><code class=\"копировать\">" + StringUtil.getSafeHtmlString(url) + "</code></pre>";
    }

    // Bot API copy_text accepts 1–256 characters. Never truncate the URL.
    public static Optional<InlineKeyboardButton> copyButton(String label, String url) {
        if (url == null || url.isBlank() || url.codePointCount(0, url.length()) > 256) return Optional.empty();
        return Optional.of(InlineKeyboardButton.builder().text(label).copyText(new CopyTextButton(url)).build());
    }
}
