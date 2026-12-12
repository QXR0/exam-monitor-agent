package com.xq.exam_monitor_agent.notice;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** 读取 notice.monitor 下的轮次间隔和采集入口，供定时任务及公告页面使用。 */
@ConfigurationProperties("notice.monitor")
public record NoticeMonitorSettings(Duration interval, List<NoticeMonitorSource> sources) {
    /** 输入轮次间隔和配置的入口，创建定时设置；没配置入口时使用空列表。 */
    public NoticeMonitorSettings {
        if (sources == null) {
            sources = List.of();
        }
    }
}
