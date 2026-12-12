package com.xq.exam_monitor_agent.notice;

import com.xq.exam_monitor_agent.agent.NoticeAgent;
import com.xq.exam_monitor_agent.tool.BrowserPageTool;
import com.xq.exam_monitor_agent.tool.NoticePreview;
import io.agentscope.core.model.transport.HttpTransportException;
import jakarta.servlet.http.HttpSession;
import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class NoticeBoardController {
    private final Logger logger = LoggerFactory.getLogger(NoticeBoardController.class);
    private final NoticeRepository noticeRepository;
    private final NoticeMonitorSettings noticeMonitorSettings;
    private final NoticeCollectionService noticeCollectionService;

    /** 输入公告库、入口配置和采集服务，创建公告浏览、试采及确认接口。 */
    public NoticeBoardController(NoticeRepository noticeRepository, NoticeMonitorSettings noticeMonitorSettings,
                                 NoticeCollectionService noticeCollectionService) {
        this.noticeRepository = noticeRepository;
        this.noticeMonitorSettings = noticeMonitorSettings;
        this.noticeCollectionService = noticeCollectionService;
    }

    /** 无入参，返回配置文件中的入口和用户已经确认的入口，按完整 URL 去重。 */
    private Set<String> GetSources() {
        Set<String> sources = new LinkedHashSet<>();
        // 先列出已配置的入口，使首次采集尚未完成的入口也有对应标签。
        for (NoticeMonitorSource noticeMonitorSource : noticeMonitorSettings.sources()) {
            if (noticeMonitorSource.url() != null && !noticeMonitorSource.url().isBlank()) {
                sources.add(noticeMonitorSource.url());
            }
        }
        sources.addAll(noticeRepository.ListConfirmedUrls());
        return sources;
    }

    /** 无入参，返回全部采集入口及已入库的公告，供页面按入口和栏目显示。 */
    @GetMapping("/api/notices")
    public Map<String, Object> GetBoard() {
        Map<String, Object> board = new LinkedHashMap<>();
        board.put("sources", GetSources());
        board.put("notices", noticeRepository.ListNotices());
        return board;
    }

    /** 输入网址和会话，返回试采编号及预览行，模型认证失败时提示检查地址和密钥。 */
    @PostMapping(value = "/api/notices/preview", consumes = "application/json")
    public ResponseEntity<?> Preview(@RequestBody Map<String, String> request, HttpSession session) {
        String url = request.get("url");
        if (url == null || url.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("message", "请填写公告列表页网址。"));
        }
        URI entryUrl;
        try {
            entryUrl = URI.create(url.strip());
        } catch (IllegalArgumentException invalidUrl) {
            return ResponseEntity.badRequest().body(Map.of("message", "网址格式有误，请检查后重试。"));
        }
        if (!BrowserPageTool.IsPublicUrl(entryUrl)) {
            return ResponseEntity.badRequest().body(Map.of("message", "请输入可访问的公网 HTTP 或 HTTPS 网址。"));
        }
        if (GetSources().contains(entryUrl.toString())) {
            return ResponseEntity.status(409).body(Map.of("message", "该网址已在定时检测中。"));
        }
        try {
            NoticePreview noticePreview = noticeCollectionService.Preview(entryUrl);
            if (noticePreview.GetResults().isEmpty()) {
                return ResponseEntity.status(422).body(Map.of("message", "没有采到有效公告，请检查是否为公告列表页。"));
            }
            session.setAttribute("noticePreview", noticePreview);
            return ResponseEntity.ok(Map.of("previewId", noticePreview.GetPreviewId(),
                    "url", entryUrl.toString(), "notices", noticePreview.GetRows()));
        } catch (NoticeAgent.ModelConfigurationException error) {
            return ResponseEntity.status(502).body(Map.of("message", error.getMessage()));
        } catch (HttpTransportException error) {
            Integer status = error.getStatusCode();
            Throwable cause = error.getCause();
            String reason = "HTTP";
            if (cause != null) {
                reason = cause.getClass().getSimpleName();
            }
            logger.warn("试采模型请求失败，HTTP {}，原因 {}", status, reason);
            String message = "无法连接试采模型，请检查后端的模型配置和网络。";
            if (Integer.valueOf(401).equals(status)) {
                message = "试采模型认证失败（HTTP 401），请检查后端的 Base URL 和 API Key 是否属于同一服务。";
            } else if (status != null) {
                message = "试采模型请求失败（HTTP " + status + "），请检查模型配置。";
            }
            return ResponseEntity.status(502).body(Map.of("message", message));
        } catch (IOException | RuntimeException error) {
            logger.warn("试采失败，网站 {}，异常类型 {}", entryUrl.getHost(), error.getClass().getSimpleName());
            return ResponseEntity.status(502).body(Map.of("message", "试采失败，请检查网页能否打开及后端模型配置后重试。"));
        }
    }

    /** 输入试采编号和会话，只确认当前会话里对应的服务端结果，成功后返回更新的公告页数据。 */
    @PostMapping("/api/notices/preview/{previewId}/confirm")
    public ResponseEntity<?> Confirm(@PathVariable String previewId, HttpSession session) {
        NoticePreview noticePreview = (NoticePreview) session.getAttribute("noticePreview");
        if (noticePreview == null || !noticePreview.GetPreviewId().equals(previewId)) {
            return ResponseEntity.status(410).body(Map.of("message", "试采已失效，请重新试采。"));
        }
        try {
            noticeCollectionService.Confirm(noticePreview);
        } catch (IOException | RuntimeException error) {
            logger.warn("保存试采结果失败，异常类型 {}", error.getClass().getSimpleName());
            return ResponseEntity.internalServerError().body(Map.of("message", "保存失败，请再次确认。"));
        }
        session.removeAttribute("noticePreview");
        return ResponseEntity.ok(GetBoard());
    }

    /** 输入试采编号和会话，丢弃对应的待确认结果，返回空响应。 */
    @DeleteMapping("/api/notices/preview/{previewId}")
    public void Cancel(@PathVariable String previewId, HttpSession session) {
        NoticePreview noticePreview = (NoticePreview) session.getAttribute("noticePreview");
        if (noticePreview != null && noticePreview.GetPreviewId().equals(previewId)) {
            session.removeAttribute("noticePreview");
        }
    }
}
