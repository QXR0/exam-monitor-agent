package com.xq.exam_monitor_agent.notice;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.xq.exam_monitor_agent.agent.NoticeAgent;
import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.common.NoticeResult;
import com.xq.exam_monitor_agent.tool.NoticePreview;
import com.xq.exam_monitor_agent.tool.NoticeTool;
import com.xq.exam_monitor_agent.tool.RecipeValidationTool;
import io.agentscope.core.agent.RuntimeContext;
import io.agentscope.harness.agent.HarnessAgent;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;

@Service
public class NoticeCollectionService {
    private final NoticeRepository noticeRepository;
    private final ObjectMapper objectMapper = new ObjectMapper();

    @Value("${notice.model}")
    private String model;

    @Value("${notice.base-url}")
    private String baseUrl;

    @Value("${notice.api-key}")
    private String apiKey;

    /** 输入公告数据库写入对象，创建可按配方采集并落库的服务。 */
    public NoticeCollectionService(NoticeRepository noticeRepository) {
        this.noticeRepository = noticeRepository;
    }

    /** 输入网站标识、入口网址和已确认的配方，保存公告及入口归属，返回实际插入或更新的公告数。 */
    public int CollectAndSave(String website, String url, List<NoticeRecipe> noticeRecipes) {
        NoticeTool noticeTool = new NoticeTool(noticeRecipes);
        List<NoticeResult> noticeResults = noticeTool.collectNotices(url);
        return noticeRepository.SaveNotices(website, url, noticeResults);
    }

    /** 输入前端提交的公网入口，内置配方未命中时按配置调用模型，返回试采结果和配方供用户确认。 */
    public NoticePreview Preview(URI entryUrl) throws IOException {
        NoticePreview noticePreview = new NoticePreview(entryUrl);
        if ("bm.scs.gov.cn".equalsIgnoreCase(entryUrl.getHost())) {
            TryRecipe(noticePreview, "recipes/scs-home.json");
        } else {
            TryRecipe(noticePreview, "recipes/dated-list.json");
        }
        if (noticePreview.GetResults().isEmpty()) {
            RuntimeContext context = RuntimeContext.builder().sessionId(noticePreview.GetPreviewId()).build();
            try (HarnessAgent agent = NoticeAgent.Build(model, baseUrl, apiKey, List.of(), noticePreview)) {
                // 公告取自 extractNotices 的实际返回值，模型负责选择来源、编写和修订配方。
                agent.call("请试采这个入口及站内公告栏目，校验配方后调用 extractNotices。入口网址为 "
                        + entryUrl, context).block(Duration.ofMinutes(4));
            }
        }
        return noticePreview;
    }

    /** 输入本次试采和内置配方路径，读取网页并按来源记录有效结果，无返回值。 */
    private void TryRecipe(NoticePreview noticePreview, String recipePath) throws IOException {
        ClassPathResource resource = new ClassPathResource(recipePath);
        NoticeRecipe recipe = RecipeValidationTool.readRecipe(resource.getContentAsString(StandardCharsets.UTF_8));
        NoticeTool noticeTool = new NoticeTool(List.of(recipe));
        URI entryUrl = noticePreview.GetEntryUrl();
        List<NoticeResult> results = noticeTool.CollectNotices(entryUrl.toString(), true);
        noticePreview.Record(entryUrl, recipe, results);
    }

    /** 输入用户确认的试采记录，序列化已验证配方并连同公告保存，返回是否首次加入。 */
    public boolean Confirm(NoticePreview noticePreview) throws IOException {
        String recipesJson = objectMapper.writeValueAsString(noticePreview.GetRecipesByPage());
        return noticeRepository.ConfirmPreview(noticePreview, recipesJson);
    }

    /** 输入前端已确认的入口网址，按对应页面的配方重新采集，返回公告的实际写入数。 */
    public int CollectConfirmed(String url) throws IOException {
        String recipesJson = noticeRepository.ReadRecipes(url);
        Map<URI, List<NoticeRecipe>> recipesByPage = objectMapper.readValue(
                recipesJson, new TypeReference<Map<URI, List<NoticeRecipe>>>() {});
        List<NoticeResult> results = new ArrayList<>();
        // Agent 可能在下级栏目找到公告，复采时按原页面打开，统一归到用户提交的入口。
        for (Map.Entry<URI, List<NoticeRecipe>> page : recipesByPage.entrySet()) {
            NoticeTool noticeTool = new NoticeTool(page.getValue());
            results.addAll(noticeTool.CollectNotices(page.getKey().toString(), true));
        }
        String website = URI.create(url).getHost().toLowerCase(Locale.ROOT);
        return noticeRepository.SaveNotices(website, url, results);
    }
}
