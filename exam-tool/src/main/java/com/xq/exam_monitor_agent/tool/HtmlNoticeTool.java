package com.xq.exam_monitor_agent.tool;

import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.common.NoticeResult;
import java.net.URI;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;

final class HtmlNoticeTool {
    private HtmlNoticeTool() {}

    /** 输入校验过的 HTML 配方、Jsoup 文档和页面最终地址，返回该栏目的公告及诊断。 */
    static NoticeResult parse(NoticeRecipe recipe, Document page, URI sourceUrl) {
        NoticeRecipe.HtmlRule list = recipe.html();
        NoticeRecipe.Title titleRule = list.title();
        NoticeRecipe.Link linkRule = list.link();
        NoticeRecipe.PublishedDate dateRule = list.publishedDate();
        List<DateTimeFormatter> formats = new ArrayList<>();
        if (dateRule != null && dateRule.formats() != null) {
            for (String pattern : dateRule.formats()) {
                formats.add(RecipeValidationTool.dateFormat(pattern));
            }
        }

        NoticeRows notices = new NoticeRows();
        for (Element row : page.select(list.itemSelector())) {
            Element titleElement = row.selectFirst(titleRule.selector());
            String title = "";
            // 按配方顺序尝试，例如先读 title 属性，属性为空再读链接文字。
            for (NoticeRecipe.Read rule : titleRule.read()) {
                title = readValue(titleElement, rule);
                if (!title.isEmpty()) {
                    break;
                }
            }
            Element linkElement = row.selectFirst(linkRule.selector());
            String href = readValue(linkElement, linkRule.read());
            String date = "";
            boolean dateIssue = false;
            if (dateRule != null) {
                Element dateElement = row.selectFirst(dateRule.selector());
                date = readValue(dateElement, dateRule.read());
                dateIssue = date.isEmpty() || !formats.isEmpty();
                for (DateTimeFormatter format : formats) {
                    try {
                        date = LocalDate.parse(date, format).toString();
                        dateIssue = false;
                        break;
                    } catch (DateTimeParseException ignored) {
                        // 继续尝试栏目配置的下一种格式。都失败时保留日期原文和行号。
                    }
                }
            }
            notices.add(title, sourceUrl, href, date, dateIssue);
        }
        return notices.result(recipe.module(), sourceUrl);
    }

    /** 输入匹配到的元素和读取规则，返回属性或正文。缺少元素时返回空字符串。 */
    private static String readValue(Element element, NoticeRecipe.Read rule) {
        if (element == null) {
            return "";
        }
        if (rule.attr() == null) {
            return element.text().strip();
        }
        return element.attr(rule.attr()).strip();
    }
}
