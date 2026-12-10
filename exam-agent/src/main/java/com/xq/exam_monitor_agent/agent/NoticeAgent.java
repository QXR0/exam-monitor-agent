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
                        模块入口用于导航，公告详情链接用于提取。页面同时含两者时，先记录下级栏目，再试采当前页面上的公告。
                        只有模块入口时，直接继续访问。每次从待访问列表取一个尚未处理的网址调用 captureSources，对新来源重复判断和试采，直到列表为空。
                        跳过已处理的入口、跳转后的页面和已采集的内嵌页，避免父子栏目互链造成循环。某个栏目打开失败时，记录网址和原因，继续其他分支。
                        如达到运行轮数上限，汇总已取得的公告并列出待访问的栏目网址。
                        hasModuleLinks=false 表示工具未识别出候选入口。结合预览判断能否提取公告；线索不足时记录原因。
                        来源是浏览器渲染后的 DOM。查看 preview 中的栏目区块、标题和公告行。预览可能截断，试采读取完整 DOM。
                        首页可能有多个栏目。用 moduleRule.selector 匹配每个区块，nameSelector 从区块内读取真实栏目名。
                        html.itemSelector 在该区块内选公告行，title、link、publishedDate 在每一行中读取。sourceUrl 可限定来源网址。
                        结构示例（选择器必须换成该页实际结构）：
                        {"moduleRule":{"selector":"section.column","nameSelector":"h2"},"html":{"itemSelector":"ul.notices > li","title":{"selector":"a","read":[{"attr":"title"},{"text":true}]},"link":{"selector":"a","read":{"attr":"href"}}}}
                        有日期时可加 html.publishedDate，如 {"selector":"time","read":{"text":true},"formats":["uuuu-MM-dd"]}。
                        详情地址已在属性中时直接读取。链接是 # 或 javascript:void(0) 且元素有 onclick 时，读取实际事件属性，
                        如 "link":{"selector":"a[onclick]","read":{"attr":"onclick"},"function":"showArticleDetail"}；function 可省略。
                        工具会从每行记录函数与完整实参并点击原始元素。勿把某篇公告的 ID 写死在配方中，勿猜测详情网址。
                        对每份候选配方调用 validateRecipe。valid 为 false 时按 message 修改，再次校验。
                        valid 为 true 时，用同一份 recipeJson 和选定的 sourceId 调用 extractNotices。
                        逐项检查返回数组里的 module、matchedCount、notices、clicks、emptyTitleCount、invalidLinkCount、duplicates 和 dateIssues。module 为空时核对栏目标题选择器。
                        零命中或字段异常时，对照来源预览核对配方。预览信息不足时如实说明，勿据此断定栏目没有公告。
                        有依据才调整来源或配方，每次改配方都重新校验、试采。当前栏目已取得所需结果或无法修正时，记录结果或原因，继续处理其他栏目。
                        按栏目和来源汇总实际提取的标题、详情链接、日期，并交代未取得结果的栏目及原因。
                        """)
                .model(model)
                .maxIters(8) // 多层栏目每层都需要导航和判断，终点还需校验和试采。
                .toolkit(tools)
                .disableWebTools()
                .build();
    }
}
