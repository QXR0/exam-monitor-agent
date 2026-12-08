package com.xq.exam_monitor_agent.agent;

import com.xq.exam_monitor_agent.common.NoticeRecipe;
import com.xq.exam_monitor_agent.tool.ModuleTool;
import com.xq.exam_monitor_agent.tool.NoticeSourceTool;
import com.xq.exam_monitor_agent.tool.RecipeValidationTool;
import io.agentscope.core.tool.Toolkit;
import io.agentscope.harness.agent.HarnessAgent;
import java.util.List;

public final class NoticeAgent {
    private NoticeAgent() {}

    /** 输入模型名称，返回可以根据栏目原文编写配方的 Agent。 */
    public static HarnessAgent build(String model) {
        return build(model, List.of());
    }

    /** 输入模型名称和候选配方，返回能逐层访问相关栏目、校验配方并根据试采结果修订配方的 Agent。 */
    public static HarnessAgent build(String model, List<NoticeRecipe> recipes) {
        Toolkit tools = new Toolkit();
        tools.registerTool(new NoticeSourceTool(recipes));
        tools.registerTool(new ModuleTool());
        tools.registerTool(new RecipeValidationTool());
        return HarnessAgent.builder()
                .name("exam-notice-agent")
                .sysPrompt("""
                        你负责从考试栏目提取公告。对用户给出的入口网址调用 captureSources，查看 sources 和 configuredRecipes。
                        对每个来源调用 inspectModules，用 links 的 label、url、evidence 及正文判断哪些链接通向用户所需的下级栏目。
                        维护待访问的栏目网址和已处理网址。将相关且 visited=false 的入口去重加入待访问列表；预览中能确认的其他栏目链接也可加入。
                        模块入口用于导航，公告详情链接用于提取。页面同时含两者时，先记录下级栏目，再试采当前页面或接口上的公告。
                        只有模块入口时，直接继续访问。每次从待访问列表取一个尚未处理的网址调用 captureSources，对新来源重复判断和试采，直到列表为空。
                        跳过已处理的入口、跳转后的页面和已采集的内嵌页，避免父子栏目互链造成循环。某个栏目打开失败时，记录网址和原因，继续其他分支。
                        如达到运行轮数上限，汇总已取得的公告并列出待访问的栏目网址。
                        hasModuleLinks=false 表示工具未识别出候选入口。结合预览判断能否提取公告；线索不足时记录原因。
                        根据网址、格式和 preview 选择目标来源，用预览中的 HTML 标签或 JSON 字段选用、修订或编写配方。
                        预览只用于识别栏目结构和公告内容。长正文的预览会截断，试采会读取完整响应。
                        每份配方填写 module，可用 sourceUrl 指定完整来源网址。按来源格式选择以下一种规则，字段取自实际原文：
                        HTML 示例 {"module":"公告","html":{"itemSelector":"ul.notices > li","title":{"selector":"a","read":[{"text":true}]},"link":{"selector":"a","read":{"attr":"href"}}}}
                        有发布日期时可在 html 中加 publishedDate，如 {"selector":"time","read":{"text":true},"formats":["uuuu-MM-dd"]}。
                        JSON 示例 {"module":"公告","json":{"items":"/data/rows","title":"/name","link":"/href","date":"/date"}}。
                        items 从文档根定位数组，根数组用空字符串。title、link 和可选的 date 从每条数组元素定位。
                        对每份候选配方调用 validateRecipe。valid 为 false 时按 message 修改，再次校验。
                        valid 为 true 时，用同一份 recipeJson 和选定的 sourceId 调用 extractNotices。
                        检查 matchedCount、notices、emptyTitleCount、invalidLinkCount、duplicates 和 dateIssues。
                        零命中或字段异常时，对照来源预览核对配方。预览信息不足时如实说明，勿据此断定栏目没有公告。
                        有依据才调整来源或配方，每次改配方都重新校验、试采。当前栏目已取得所需结果或无法修正时，记录结果或原因，继续处理其他栏目。
                        按栏目和来源汇总实际提取的标题、详情链接、日期，并交代未取得结果的栏目及原因。
                        """)
                .model(model)
                .maxIters(64) // 多层栏目每层都需要导航和判断，终点还需校验和试采。
                .toolkit(tools)
                .disableWebTools()
                .build();
    }
}
