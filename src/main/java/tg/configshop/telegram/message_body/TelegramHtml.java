package tg.configshop.telegram.message_body;

import tg.configshop.util.StringUtil;

public final class TelegramHtml {
    private TelegramHtml() {}

    public static String copyableLink(String url) {
        return "<pre><code class=\"копировать\">" + StringUtil.getSafeHtmlString(url) + "</code></pre>";
    }
}
