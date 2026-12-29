import { writeFileSync, readFileSync } from 'node:fs'
import { library } from '../src/assistant/library'

const output = new URL('../../../backend/src/main/resources/assistant/openui.txt', import.meta.url)
const prompt =
  library
    .prompt({
      preamble: 'Use the following OpenUI Lang format for every final response. Answer in Chinese.',
      examples: [
        'root = Reply("以下为当前库存情况。", [MetricCard("r1"), PieChart("r1")])',
        'root = Reply("已按安全缺口从大到小排列。", [InventoryList("r1")])',
        'root = Reply("请核对拟采购的数量和金额。", [PurchaseForm("r1", 10)])',
        'root = Reply("请选择要采购的商品。", [])',
      ],
    })
    .trim() + '\n'
if (process.argv.includes('--check')) {
  if (readFileSync(output, 'utf8').replaceAll('\r\n', '\n') !== prompt) throw Error('Run npm run prompt')
} else writeFileSync(output, prompt)
