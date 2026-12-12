package com.xq.exam_monitor_agent.notice;

import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.tool.RecipeValidationTool;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

@Component
@EnableConfigurationProperties(NoticeMonitorSettings.class)
public class NoticeMonitor implements Runnable {
    private final Logger logger = LoggerFactory.getLogger(NoticeMonitor.class);
    private final ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
    private final NoticeMonitorSettings noticeMonitorSettings;
    private final NoticeCollectionService noticeCollectionService;
    private final NoticeRepository noticeRepository;

    /** 输入定时配置、采集服务和公告库，创建按顺序处理文件及页面入口的任务。 */
    public NoticeMonitor(NoticeMonitorSettings noticeMonitorSettings, NoticeCollectionService noticeCollectionService,
                         NoticeRepository noticeRepository) {
        this.noticeMonitorSettings = noticeMonitorSettings;
        this.noticeCollectionService = noticeCollectionService;
        this.noticeRepository = noticeRepository;
    }

    /** 无入参，应用启动完成后立即开始第一轮，以后每轮结束再计时，无返回值。 */
    @EventListener(ApplicationReadyEvent.class)
    public void Start() {
        Duration interval = noticeMonitorSettings.interval();
        if (interval == null || interval.toMillis() < 1) {
            throw new IllegalArgumentException("notice.monitor.interval 需要至少 1 毫秒");
        }
        executor.scheduleWithFixedDelay(this, 0, interval.toMillis(), TimeUnit.MILLISECONDS);
    }

    /** 无入参，执行一轮配置中的采集并落库，无返回值。run 是 Java Runnable 接口规定的方法名。 */
    @Override
    public void run() {
        Set<String> configuredUrls = new HashSet<>();
        // 在同一线程里依次处理各个入口；单个入口失败后，其他入口仍可采集。
        for (NoticeMonitorSource noticeMonitorSource : noticeMonitorSettings.sources()) {
            configuredUrls.add(noticeMonitorSource.url());
            if (executor.isShutdown()) {
                return;
            }
            try {
                if (noticeMonitorSource.recipeFiles() == null || noticeMonitorSource.recipeFiles().isEmpty()) {
                    throw new IllegalArgumentException("此入口缺少 recipe-files 配方文件");
                }
                List<NoticeRecipe> noticeRecipes = new ArrayList<>();
                // 一个入口可以包含多个栏目，按配置顺序读取并校验每份 JSON 配方。
                for (String recipeFile : noticeMonitorSource.recipeFiles()) {
                    String recipeJson = Files.readString(Path.of(recipeFile));
                    noticeRecipes.add(RecipeValidationTool.readRecipe(recipeJson));
                }
                int savedCount = noticeCollectionService.CollectAndSave(
                        noticeMonitorSource.website(), noticeMonitorSource.url(), noticeRecipes);
                logger.info("定时采集完成，入口 {}，写入 {} 条公告", noticeMonitorSource.url(), savedCount);
            } catch (IOException | RuntimeException error) {
                logger.warn("定时采集失败，入口 {}，原因 {}", noticeMonitorSource.url(), error.getMessage());
            }
        }

        // 每轮重新读已确认的网址，应用运行期间新加入的入口会在下一轮生效。
        try {
            for (String url : noticeRepository.ListConfirmedUrls()) {
                if (executor.isShutdown()) {
                    return;
                }
                if (configuredUrls.contains(url)) {
                    continue;
                }
                try {
                    int savedCount = noticeCollectionService.CollectConfirmed(url);
                    logger.info("定时采集完成，入口 {}，写入 {} 条公告", url, savedCount);
                } catch (IOException | RuntimeException error) {
                    logger.warn("定时采集失败，入口 {}，原因 {}", url, error.getMessage());
                }
            }
        } catch (RuntimeException error) {
            // 定时线程抛出异常会取消后续轮次。数据库暂时不可用时，下一轮重新读取。
            logger.warn("读取已确认入口失败，原因 {}", error.getMessage());
        }
    }

    /** 无入参，应用关闭时停止后续轮次并中断正在执行的任务，无返回值。 */
    @PreDestroy
    public void Stop() {
        executor.shutdownNow();
    }
}
