package com.xq.exam_monitor_agent.tool;

import com.xq.exam_monitor_agent.common.Notice;
import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.common.NoticeResult;
import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** 一次试采的实际结果。浏览器只接收编号和公告，配方留在本次会话中等用户确认。 */
public final class NoticePreview {
    private final String previewId = UUID.randomUUID().toString();
    private final URI entryUrl;
    private final Map<URI, List<NoticeRecipe>> recipesByPage = new LinkedHashMap<>();
    private final List<NoticeResult> results = new ArrayList<>();

    /** 输入用户粘贴的入口地址，创建一个空的试采结果。 */
    public NoticePreview(URI entryUrl) {
        this.entryUrl = entryUrl;
    }

    /** 输入实际打开的页面、校验通过的配方和工具结果，只记录有公告的试采，无返回值。 */
    public synchronized void Record(URI pageUrl, NoticeRecipe noticeRecipe, List<NoticeResult> noticeResults) {
        // 同一入口内可能有多个 iframe。按实际来源保存配方，每个有效栏目均保留结果。
        for (NoticeResult noticeResult : noticeResults) {
            if (noticeResult.validCount() == 0) {
                continue;
            }
            NoticeRecipe boundRecipe = new NoticeRecipe(noticeRecipe.module(), noticeResult.sourceUrl(),
                    noticeRecipe.html(), noticeRecipe.moduleRule());
            recipesByPage.putIfAbsent(pageUrl, new ArrayList<>());
            List<NoticeRecipe> recipes = recipesByPage.get(pageUrl);
            if (!recipes.contains(boundRecipe)) {
                recipes.add(boundRecipe);
            }
            results.add(noticeResult);
        }
    }

    /** 无入参，返回用于核对确认操作的随机试采编号。 */
    public String GetPreviewId() {
        return previewId;
    }

    /** 无入参，返回用户填写的完整入口地址。 */
    public URI GetEntryUrl() {
        return entryUrl;
    }

    /** 无入参，返回按实际打开的页面归类的配方，供确认后定时复采。 */
    public Map<URI, List<NoticeRecipe>> GetRecipesByPage() {
        return recipesByPage;
    }

    /** 无入参，返回保留日期诊断的原始栏目结果，供确认时落库。 */
    public List<NoticeResult> GetResults() {
        return results;
    }

    /** 无入参，按落库时的链接去重规则返回前端预览行。 */
    public List<Map<String, String>> GetRows() {
        Map<String, Map<String, String>> rows = new LinkedHashMap<>();
        // 同一条公告可能同时出现在首页和栏目页，预览里只显示一次。
        for (NoticeResult noticeResult : results) {
            String moduleName = noticeResult.module();
            if (moduleName != null && moduleName.isBlank()) {
                moduleName = null;
            }
            // 各字段分别取第一次读到的有效值，和公告库的写入顺序一致。
            for (Notice notice : noticeResult.notices()) {
                rows.putIfAbsent(notice.link(), new LinkedHashMap<>());
                Map<String, String> row = rows.get(notice.link());
                row.put("sourceUrl", entryUrl.toString());
                row.put("url", notice.link());
                row.putIfAbsent("title", notice.title());
                row.putIfAbsent("moduleName", moduleName);
                row.putIfAbsent("publishedAt", notice.publishedAt());
            }
        }
        return List.copyOf(rows.values());
    }
}
