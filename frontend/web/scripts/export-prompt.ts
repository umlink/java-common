import { writeFileSync, readFileSync } from 'node:fs'
import { generatePrompt } from '@openuidev/react-lang'
import { openuiChatLibrary } from '@openuidev/react-ui/genui-lib'
import { library } from '../src/assistant/library'
import { chartTypes, stockFields } from '../src/assistant/chartData'

const output = new URL('../../../backend/src/main/resources/assistant/openui.txt', import.meta.url)
const spec = library.toSpec()
// Keep all signatures. Only the query-bound widgets need the extra data-source guidance.
for (const name of Object.keys(openuiChatLibrary.components)) {
  if (!Object.hasOwn(chartTypes, name)) delete spec.components[name].description
}
const prompt =
  generatePrompt({
    ...spec,
    componentGroups: spec.componentGroups?.map(({ name, components }) => ({ name, components })),
    bindings: true,
    builtinFunctions: false,
    preamble: 'Use OpenUI Lang for every final response. Write all visible text in Simplified Chinese.',
    examples: [
      'root = Card([TextContent("以下为库存概况和分类占比。"), MetricCard("r1"), PieChart("r1"), FollowUpBlock([FollowUpItem("哪些商品缺货？"), FollowUpItem("按供应商生成补货建议")])])',
      'root = Card([TextContent("按安全缺口从大到小排列。"), InventoryList("r1")])',
      'root = Card([TextContent("横轴为商品，纵轴为件数。"), LineChart("r1", ["现货", "安全库存"])])',
      'root = Card([CardHeader("库存预警"), Tabs([TabItem("chart", "对比图", [BarChart("r1")]), TabItem("detail", "明细", [DataTable("r1")])])])',
      'root = Card([TextContent("请核对拟采购数量和金额。"), PurchaseForm("r1", 10)])',
      'root = Card([TextContent("你想采购哪种商品？")])',
    ],
    additionalRules: [
      '图表第一参数必须是工具返回的本轮 ref。禁止传原始数组、列、Series 或捏造数据。保留用户指定的图表类型。',
      'items/item 按商品，fields 取 ' +
        Object.keys(stockFields).join('、') +
        '，默认比较现货与安全库存。散点图前两项为 X、Y，饼图、径向图、单条堆叠图使用首项。',
      'overview 的 fields 选 ["分类"] 或 ["库存状态"]。plan 按供应商，orders 按单号，order 按明细，选 ["采购数量"] 或 ["采购金额"]。',
      '通用 Table 和 EditableTable 仅用于说明或草稿。真实业务明细用 InventoryList、DataTable、ReplenishmentPlan、PurchaseOrderCard，采购预填只用 PurchaseForm。',
      '禁止生成 URL、来源、密码框、外部图片、@OpenUrl 或任何业务写动作。交互只用本地状态、FollowUpBlock 或 @ToAssistant 追问。',
    ],
  }).trim() + '\n'

if (process.argv.includes('--check')) {
  if (readFileSync(output, 'utf8').replaceAll('\r\n', '\n') !== prompt) throw Error('Run npm run prompt')
} else writeFileSync(output, prompt)
