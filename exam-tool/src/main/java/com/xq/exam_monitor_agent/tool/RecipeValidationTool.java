package com.xq.exam_monitor_agent.tool;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.MapperFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.cfg.CoercionAction;
import com.fasterxml.jackson.databind.cfg.CoercionInputShape;
import com.fasterxml.jackson.databind.cfg.MutableCoercionConfig;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.IntNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.databind.type.LogicalType;
import com.xq.exam_monitor_agent.common.NoticeRecipe;
import java.net.URI;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.List;
import java.util.Locale;
import org.jsoup.nodes.Document;
import org.jsoup.select.QueryParser;

public final class RecipeValidationTool {
    private RecipeValidationTool() {}

    private static final int MAX_JSON_LENGTH = 32_768;
    private static final int MAX_SELECTOR_LENGTH = 256;
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)
            .build();

    static {
        // 栏目名和字段路径都必须是字符串，避免把误填的数字或布尔值当成名称。
        MutableCoercionConfig text = JSON.coercionConfigFor(LogicalType.Textual);
        text.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        text.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
        text.setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
    }

    /** 输入一份配方 JSON，返回校验后的栏目配方。旧 HTML 样本也从此入口读取。 */
    public static NoticeRecipe readRecipe(String json) {
        if (json == null || json.length() > MAX_JSON_LENGTH) {
            throw new IllegalArgumentException("配方 JSON 缺失或超过长度限制");
        }
        ObjectNode document;
        try {
            document = JSON.readValue(json, ObjectNode.class);
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("配方 JSON 无效：" + e.getOriginalMessage(), e);
        }
        if (document == null) {
            throw new IllegalArgumentException("需要 JSON 对象");
        }
        // 已保存的旧配方有三项固定设置。只接受旧执行器支持的组合，再按当前格式读取。
        if (document.has("schemaVersion")) {
            if (!IntNode.valueOf(1).equals(document.get("schemaVersion"))) {
                throw new IllegalArgumentException("无法读取这个版本的旧配方");
            }
            ObjectNode oldIdentity = JSON.createObjectNode().put("by", "detailUrl");
            if (!oldIdentity.equals(document.get("identity"))) {
                throw new IllegalArgumentException("旧配方需要按详情 URL 识别公告");
            }
            JsonNode link = document.path("list").path("link");
            if (!(link instanceof ObjectNode oldLink) || !"responseUrl".equals(oldLink.path("resolveAgainst").textValue())) {
                throw new IllegalArgumentException("旧配方需要按最终响应地址补全链接");
            }
            document.remove("schemaVersion");
            document.remove("identity");
            oldLink.remove("resolveAgainst");
        }
        if (document.has("list")) {
            // 旧样本的 GET 已由浏览器导航完成。其他请求不能当成 GET 悄悄执行。
            JsonNode request = document.remove("request");
            ObjectNode get = JSON.createObjectNode().put("method", "GET");
            if (request instanceof ObjectNode oldRequest && oldRequest.has("fields")) {
                JsonNode fields = oldRequest.get("fields");
                if (fields.isNull() || (fields.isObject() && fields.isEmpty())) {
                    oldRequest.remove("fields");
                }
            }
            if (!get.equals(request)) {
                throw new IllegalArgumentException("旧配方需要 GET，请用实际响应的解析规则迁移表单配方");
            }
            if (document.has("html") || document.has("json")) {
                throw new IllegalArgumentException("旧 list 不能与新栏目规则混用");
            }
            document.set("html", document.remove("list"));
            if (!document.has("module")) {
                document.put("module", "notices");
            }
        }
        try {
            NoticeRecipe recipe = JSON.treeToValue(document, NoticeRecipe.class);
            validate(recipe);
            return recipe;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("配方字段无效：" + e.getOriginalMessage(), e);
        }
    }

    /** 输入一份栏目配方，逐项校验。成功时直接返回，配置错误时抛出异常。 */
    public static void validate(NoticeRecipe recipe) {
        if (recipe == null) {
            throw new IllegalArgumentException("配方不能为空");
        }
        validateName(recipe.module(), "module");
        if (recipe.sourceUrl() != null && !isHttpUrl(recipe.sourceUrl())) {
            throw new IllegalArgumentException("sourceUrl 需要完整的 HTTP(S) 地址");
        }
        // 两种规则都缺失或都填写时，无法确定该用哪种解析方式。
        if ((recipe.html() == null) == (recipe.json() == null)) {
            throw new IllegalArgumentException("每个栏目需要 html 或 json 中的一种解析规则");
        }
        NoticeRecipe.JsonRule json = recipe.json();
        if (json != null) {
            validatePointer(json.items(), "json.items", true);
            validatePointer(json.title(), "json.title", false);
            validatePointer(json.link(), "json.link", false);
            if (json.date() != null) {
                validatePointer(json.date(), "json.date", false);
            }
            return;
        }

        NoticeRecipe.HtmlRule list = recipe.html();
        if (list.title() == null || list.link() == null) {
            throw new IllegalArgumentException("html.title 和 html.link 必填");
        }
        validateSelector(list.itemSelector(), "html.itemSelector");

        // 同一条公告的标题可以先读 title 属性，再用链接文字兜底。依次检查每一种读法。
        NoticeRecipe.Title title = list.title();
        validateSelector(title.selector(), "title.selector");
        List<NoticeRecipe.Read> reads = title.read();
        if (reads == null || reads.isEmpty() || reads.size() > 8) {
            throw new IllegalArgumentException("title.read 需要 1 到 8 条读取规则");
        }
        for (NoticeRecipe.Read rule : reads) {
            validateReadRule(rule, "title.read");
        }

        // 链接必须能从 href 等属性读出地址。
        NoticeRecipe.Link link = list.link();
        validateSelector(link.selector(), "link.selector");
        validateReadRule(link.read(), "link.read");
        if (link.read().attr() == null) {
            throw new IllegalArgumentException("link.read 需要指定链接属性");
        }

        NoticeRecipe.PublishedDate date = list.publishedDate();
        if (date == null) {
            return; // 栏目可以只采集标题和详情链接。
        }
        validateSelector(date.selector(), "publishedDate.selector");
        validateReadRule(date.read(), "publishedDate.read");
        List<String> formats = date.formats();
        if (formats == null) {
            return; // 没有配置格式时，执行器保留日期原文。
        }
        if (formats.size() > 8) {
            throw new IllegalArgumentException("publishedDate.formats 最多支持 8 项");
        }
        for (String format : formats) {
            dateFormat(format);
        }
    }

    /** 输入配方、实际来源和已经解码的正文，返回该正文是否包含配方指定的列表。 */
    static boolean matches(NoticeRecipe recipe, URI sourceUrl, Document html, JsonNode json) {
        if (recipe.sourceUrl() != null && !recipe.sourceUrl().equals(sourceUrl)) {
            return false;
        }
        if (recipe.html() != null) {
            return html != null && html.selectFirst(recipe.html().itemSelector()) != null;
        }
        return json != null && json.at(recipe.json().items()).isArray();
    }

    /** 输入 JSON Pointer 和字段名，校验路径写法。公告数组可以用空字符串指向文档根节点。 */
    private static void validatePointer(String path, String field, boolean allowRoot) {
        if (allowRoot && "".equals(path)) {
            return;
        }
        if (path == null || !path.startsWith("/") || path.matches("(?s).*~(?![01]).*")) {
            throw new IllegalArgumentException(field + " 需要有效的 JSON Pointer");
        }
    }

    /** 输入 CSS 选择器和字段名，检查能否编译，失败时报告出错的字段。 */
    private static void validateSelector(String value, String field) {
        if (value == null || value.isBlank() || value.length() > MAX_SELECTOR_LENGTH) {
            throw new IllegalArgumentException(field + " 需要 1 到 " + MAX_SELECTOR_LENGTH + " 个字符");
        }
        try {
            QueryParser.parse(value);
        } catch (RuntimeException e) {
            throw new IllegalArgumentException(field + " 不是有效的 CSS 选择器", e);
        }
    }

    /** 输入读取规则和字段名，检查是否只选了属性或正文中的一种。 */
    private static void validateReadRule(NoticeRecipe.Read rule, String field) {
        if (rule == null) {
            throw new IllegalArgumentException(field + " 必填");
        }
        if (rule.attr() != null) {
            validateName(rule.attr(), field + ".attr");
            if (rule.text() != null) {
                throw new IllegalArgumentException(field + " 不能同时指定 attr 和 text");
            }
        } else if (!Boolean.TRUE.equals(rule.text())) {
            throw new IllegalArgumentException(field + " 需要 attr 或 text=true");
        }
    }

    /** 输入日期格式，返回严格校验年月日的解析器。 */
    static DateTimeFormatter dateFormat(String pattern) {
        if (pattern == null || pattern.isBlank() || pattern.length() > 80) {
            throw new IllegalArgumentException("日期格式为空或过长");
        }
        return new DateTimeFormatterBuilder().appendPattern(pattern).parseDefaulting(ChronoField.ERA, 1)
                .toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    }

    /** 输入可能为空的网址，返回它是否为完整的 HTTP(S) 地址。 */
    static boolean isHttpUrl(URI url) {
        return url != null && url.getHost() != null && url.getRawUserInfo() == null
                && ("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()));
    }

    /** 输入名称和对应字段名，名称缺失或过长时抛出异常。 */
    private static void validateName(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 128) {
            throw new IllegalArgumentException(field + " 缺失或过长");
        }
    }
}
