package com.xq.exam_monitor_agent;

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
import java.net.URI;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.jsoup.select.QueryParser;

public class RecipeValidator {
    private static final int MAX_JSON_LENGTH = 32_768;
    private static final int MAX_SELECTOR_LENGTH = 256;
    private static final ObjectMapper JSON = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)     //禁止 JSON 对象出现重复字段
            .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)   //禁止 JSON 主体后面出现多余的数据。
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES) // 拒绝拼错或未定义的字段名
            .enable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)//禁止 JSON 中的 null 被赋值给 Java 基本数据类型
            .disable(DeserializationFeature.ACCEPT_FLOAT_AS_INT)       //禁止将浮点数自动转换为整数
            .disable(MapperFeature.ALLOW_COERCION_OF_SCALARS)           //禁止将字符串、数字、布尔值等标量类型自动转换为其他类型
            .build();

    static {
        // 配方里写字符串的地方要用双引号，例如表单值 "1"。数字 1 不能自动当成 "1"。
        MutableCoercionConfig text = JSON.coercionConfigFor(LogicalType.Textual);
        text.setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail);
        text.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail);
        text.setCoercion(CoercionInputShape.Float, CoercionAction.Fail);
    }

    public static ListRecipe readRecipe(String json) {
        ObjectNode document = decode(json, ObjectNode.class);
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
        try {
            ListRecipe recipe = JSON.treeToValue(document, ListRecipe.class);
            validate(recipe);
            return recipe;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("配方字段无效：" + e.getOriginalMessage(), e);
        }
    }

    public static SourceConfig readSource(String json) {
        SourceConfig source = decode(json, SourceConfig.class);
        validateName(source.sourceId(), "sourceId");
        validateName(source.recipeId(), "recipeId");
        if (source.activeVersion() <= 0) {
            throw new IllegalArgumentException("activeVersion 必须为正整数");
        }
        URI url = source.entryUrl();
        if (!isHttpUrl(url)) {
            throw new IllegalArgumentException("entryUrl 需要完整的 HTTP(S) 地址");
        }
        Map<String, String> params = source.params();
        if (params == null) {
            params = Map.of(); // 没有填写 params 时，用空的参数表。
        }
        if (params.size() > 32) {
            throw new IllegalArgumentException("params 最多支持 32 项");
        }
        for (Map.Entry<String, String> entry : params.entrySet()) {
            validateName(entry.getKey(), "params 参数名");
            String value = entry.getValue();
            if (value == null || value.length() > 1024) {
                throw new IllegalArgumentException("params 参数值过长或缺失");
            }
        }
        return new SourceConfig(source.sourceId(), url, source.recipeId(), source.activeVersion(), Map.copyOf(params));
    }

    private static <T> T decode(String json, Class<T> type) {
        if (json == null || json.length() > MAX_JSON_LENGTH) {
            throw new IllegalArgumentException("JSON 缺失或超过长度限制");
        }
        try {
            T value = JSON.readValue(json, type);
            if (value == null) {
                throw new IllegalArgumentException("需要 JSON 对象");
            }
            return value;
        } catch (JsonProcessingException e) {
            throw new IllegalArgumentException("配方或栏目 JSON 无效：" + e.getOriginalMessage(), e);
        }
    }

    /** 校验手写或从 JSON 读入的配方。遇到错误抛出异常，通过后执行器才能处理 HTML。 */
    public static void validate(ListRecipe recipe) {
        if (recipe == null) {
            throw new IllegalArgumentException("配方不能为空");
        }
        validateRequest(recipe.request());

        ListRecipe.ListRule list = recipe.list();
        if (list == null || list.title() == null || list.link() == null) {
            throw new IllegalArgumentException("list、title 和 link 必填");
        }
        validateSelector(list.itemSelector(), "list.itemSelector");

        // 同一条公告的标题可以先读 title 属性，再用链接文字兜底。依次检查每一种读法。
        ListRecipe.Title title = list.title();
        validateSelector(title.selector(), "title.selector");
        List<ListRecipe.Read> reads = title.read();
        if (reads == null || reads.isEmpty() || reads.size() > 8) {
            throw new IllegalArgumentException("title.read 需要 1 到 8 条读取规则");
        }
        for (ListRecipe.Read rule : reads) {
            validateReadRule(rule, "title.read");
        }

        // 链接必须能从 href 等属性读出地址。
        ListRecipe.Link link = list.link();
        validateSelector(link.selector(), "link.selector");
        validateReadRule(link.read(), "link.read");
        if (link.read().attr() == null) {
            throw new IllegalArgumentException("link.read 需要指定链接属性");
        }

        ListRecipe.PublishedDate date = list.publishedDate();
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

    private static void validateRequest(ListRecipe.Request request) {
        if (request == null) {
            throw new IllegalArgumentException("request 必填");
        }
        Map<String, ListRecipe.FormField> fields = request.fields();
        if ("GET".equals(request.method())) {
            if (fields != null && !fields.isEmpty()) {
                throw new IllegalArgumentException("GET 不接受表单字段");
            }
            return;
        }
        if (!"POST_FORM".equals(request.method())) {
            throw new IllegalArgumentException("request.method 仅支持 GET 或 POST_FORM");
        }
        if (fields == null || fields.isEmpty() || fields.size() > 32) {
            throw new IllegalArgumentException("POST_FORM 需要 1 到 32 个字段");
        }
        for (Map.Entry<String, ListRecipe.FormField> entry : fields.entrySet()) {
            String key = entry.getKey();
            validateName(key, "表单字段名");
            ListRecipe.FormField field = entry.getValue();
            if (field == null) {
                throw new IllegalArgumentException("表单字段 " + key + " 缺少取值规则");
            }
            boolean hasLiteral = field.literal() != null;
            boolean hasParam = field.fromParam() != null;
            // 两者相等表示两项都填了，或两项都没填。
            if (hasLiteral == hasParam) {
                throw new IllegalArgumentException("表单字段 " + key + " 必须选择 literal 或 fromParam 之一");
            }
            if (hasParam) {
                validateName(field.fromParam(), "fromParam");
            } else if (field.literal().length() > 1024) {
                throw new IllegalArgumentException("literal 过长");
            }
        }
    }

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

    private static void validateReadRule(ListRecipe.Read rule, String field) {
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

    static DateTimeFormatter dateFormat(String pattern) {
        if (pattern == null || pattern.isBlank() || pattern.length() > 80) {
            throw new IllegalArgumentException("日期格式为空或过长");
        }
        return new DateTimeFormatterBuilder().appendPattern(pattern).parseDefaulting(ChronoField.ERA, 1)
                .toFormatter(Locale.ROOT).withResolverStyle(ResolverStyle.STRICT);
    }

    static boolean isHttpUrl(URI url) {
        return url != null && url.getHost() != null && url.getRawUserInfo() == null
                && ("http".equalsIgnoreCase(url.getScheme()) || "https".equalsIgnoreCase(url.getScheme()));
    }

    private static void validateName(String value, String field) {
        if (value == null || value.isBlank() || value.length() > 128) {
            throw new IllegalArgumentException(field + " 缺失或过长");
        }
    }
}
