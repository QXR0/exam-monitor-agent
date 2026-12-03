package com.xq.exam_monitor_agent;

import java.util.ArrayList;
import java.util.List;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.select.Elements;

public class RecipeExcutor {
    public List<Notice> excuteRecipe(String html, HtmlRecipeDTO recipeDTO, String pageUrl) {
        Document page = Jsoup.parse(html, pageUrl);
        HtmlRecipeDTO.ListRule listRule = recipeDTO.listRule;
        HtmlRecipeDTO.TitleRule titleRule = listRule.titleRule();
        HtmlRecipeDTO.LinkRule linkRule = listRule.linkRule();
        HtmlRecipeDTO.DateRule dateRule = listRule.dateRule();
        String linkAttribute = linkRule.readRule().attr();
        if (linkAttribute == null || linkAttribute.isBlank()) {
            throw new IllegalArgumentException("链接规则需要指定属性，例如 href");
        }

        // 例如，一条公告占一个 <li>，这里就找出公告列表中的所有 <li>。
        Elements rows = page.select(listRule.itemSelector());
        List<Notice> notices = new ArrayList<>();
        for (Element row : rows) {
            Element titleElement = row.selectFirst(titleRule.selector());
            String title = readValue(titleElement, titleRule.readRule());

            Element linkElement = row.selectFirst(linkRule.selector());
            String url = readLink(linkElement, linkAttribute);
            if (title.isBlank() || url.isEmpty()) {
                continue; // 跳过这条，接着读下一条公告。
            }

            String date = "";
            if (dateRule != null) {
                Element dateElement = row.selectFirst(dateRule.selector());
                date = readValue(dateElement, dateRule.readRule());
            }
            notices.add(new Notice(title, url, date));
        }
        return notices;
    }

    private String readValue(Element element, HtmlRecipeDTO.ReadRule rule) {
        if (element == null) {
            return "";
        }
        String attribute = rule.attr();
        if (attribute != null && !attribute.isBlank()) {
            String value = element.attr(attribute).strip();
            if (!value.isEmpty()) {
                return value;
            }
        }
        if (Boolean.TRUE.equals(rule.text())) {
            return element.text();
        }
        return "";
    }

    private String readLink(Element linkElement, String attribute) {
        if (linkElement == null) {
            return "";
        }
        String href = linkElement.attr(attribute).strip();
        if (href.isEmpty() || href.startsWith("#")) {
            return "";
        }
        String url = linkElement.absUrl(attribute);
        if (url.startsWith("https://") || url.startsWith("http://")) {
            return url;
        }
        return "";
    }
}
