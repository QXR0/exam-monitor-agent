package com.xq.exam_monitor_agent.notice;

import com.xq.exam_monitor_agent.common.Notice;
import com.xq.exam_monitor_agent.common.NoticeResult;
import com.xq.exam_monitor_agent.tool.NoticePreview;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class NoticeRepository {
    // excluded 表示本次准备插入的公告，notice 表示库里同站同链接的旧公告。
    private static final String SAVE_NOTICE = """
            INSERT INTO notice (module_name, url, title, published_at, website)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (website, url) DO UPDATE SET
                module_name = COALESCE(notice.module_name, excluded.module_name),
                published_at = COALESCE(excluded.published_at, notice.published_at)
            WHERE (notice.module_name IS NULL AND excluded.module_name IS NOT NULL)
               OR (excluded.published_at IS NOT NULL AND excluded.published_at IS NOT notice.published_at)
            """;

    private final JdbcTemplate jdbcTemplate;

    /** 输入 Spring 提供的 JDBC 模板，创建写入公告表的对象。 */
    public NoticeRepository(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** 输入配置中的网站标识和一批栏目采集结果，在一个事务中保存，返回实际插入或更新的公告数。 */
    @Transactional
    public int SaveNotices(String website, List<NoticeResult> noticeResults) {
        return SaveNotices(website, null, noticeResults);
    }

    /** 输入网站标识、采集入口及栏目结果，在同一事务中保存公告和入口归属，返回公告表的实际写入条数。 */
    @Transactional
    public int SaveNotices(String website, String entryUrl, List<NoticeResult> noticeResults) {
        if (website == null || website.isBlank()) {
            throw new IllegalArgumentException("保存公告需要提供网站标识");
        }
        Map<String, String> titlesByUrl = new LinkedHashMap<>();
        Map<String, String> modulesByUrl = new HashMap<>();
        Map<String, String> datesByUrl = new HashMap<>();
        // 按采集顺序处理各栏目，空白栏目名在数据库中用 NULL 表示。
        for (NoticeResult noticeResult : noticeResults) {
            String moduleName = noticeResult.module();
            if (moduleName != null && moduleName.isBlank()) {
                moduleName = null;
            }
            // 同一链接可出现在多行或多个栏目，三个字段分别保留首次取得的非空值。
            for (Notice notice : noticeResult.notices()) {
                titlesByUrl.putIfAbsent(notice.link(), notice.title());
                modulesByUrl.putIfAbsent(notice.link(), moduleName);
                datesByUrl.putIfAbsent(notice.link(), notice.publishedAt());
            }
        }

        int savedCount = 0;
        // 每个详情链接只提交一次，SQL 会跳过日期和栏目都无需更新的旧记录。
        for (Map.Entry<String, String> entry : titlesByUrl.entrySet()) {
            String url = entry.getKey();
            savedCount += jdbcTemplate.update(SAVE_NOTICE, modulesByUrl.get(url), url, entry.getValue(),
                    datesByUrl.get(url), website.strip());
            if (entryUrl != null && !entryUrl.isBlank()) {
                // 同一公告首次由另一个入口采集时，公告本身可能没有变化，也要保存这次入口归属。
                jdbcTemplate.update("""
                        INSERT INTO notice_entry (notice_id, entry_url, module_name)
                        SELECT id, ?, ? FROM notice WHERE website = ? AND url = ?
                        ON CONFLICT (notice_id, entry_url) DO UPDATE SET module_name = excluded.module_name
                        WHERE notice_entry.module_name IS NULL AND excluded.module_name IS NOT NULL
                        """, entryUrl, modulesByUrl.get(url), website.strip(), url);
            }
        }
        return savedCount;
    }

    /** 无入参，返回各入口的公告、栏目、标题、详情地址和日期；旧公告用原网站标识显示。 */
    public List<Map<String, Object>> ListNotices() {
        return jdbcTemplate.queryForList("""
                SELECT COALESCE(e.entry_url, n.website) AS sourceUrl,
                       CASE WHEN e.notice_id IS NULL THEN n.module_name ELSE e.module_name END AS moduleName,
                       n.title, n.url, n.published_at AS publishedAt
                FROM notice n LEFT JOIN notice_entry e ON e.notice_id = n.id
                ORDER BY n.published_at DESC, n.id DESC, e.entry_url
                """);
    }

    /** 无入参，返回所有通过页面确认过的入口，顺序与加入顺序一致。 */
    public List<String> ListConfirmedUrls() {
        return jdbcTemplate.queryForList("SELECT entry_url FROM notice_source ORDER BY rowid", String.class);
    }

    /** 输入已确认的入口，返回它上一次试采通过并保存的配方 JSON。 */
    public String ReadRecipes(String url) {
        return jdbcTemplate.queryForObject("SELECT recipes_json FROM notice_source WHERE entry_url = ?", String.class, url);
    }

    /** 输入服务端保留的试采和配方 JSON，在同一事务中保存配方与这批公告，返回是否首次加入。 */
    @Transactional
    public boolean ConfirmPreview(NoticePreview noticePreview, String recipesJson) {
        String url = noticePreview.GetEntryUrl().toString();
        int inserted = jdbcTemplate.update("""
                INSERT INTO notice_source (entry_url, recipes_json) VALUES (?, ?)
                ON CONFLICT (entry_url) DO NOTHING
                """, url, recipesJson);
        if (inserted == 0) {
            return false;
        }
        String website = noticePreview.GetEntryUrl().getHost().toLowerCase(Locale.ROOT);
        SaveNotices(website, url, noticePreview.GetResults());
        return true;
    }
}
