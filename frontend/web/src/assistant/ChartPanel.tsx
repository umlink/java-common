import { useState, type ReactNode } from 'react'
import {
  AreaChartCondensed,
  BarChartCondensed,
  HorizontalBarChart,
  LineChartCondensed,
  PieChart,
  RadarChart,
  RadialChart,
  ScatterChart,
  SingleStackedBar,
} from '@openuidev/react-ui/Charts'
import { Button } from '@openuidev/react-ui/Button'
import { Select, SelectContent, SelectItem, SelectTrigger, SelectValue } from '@openuidev/react-ui/Select'
import { Table, TableBody, TableCell, TableHead, TableHeader, TableRow } from '@openuidev/react-ui/Table'
import { Empty } from '../components/shared'
import { chartNames, chartTypes, type ChartData, type ChartName } from './chartData'

const palette = ['#098672', '#da8a30', '#5486c7', '#9575bf', '#ca606d', '#559da3']
const multi = {
  AreaChart: AreaChartCondensed,
  BarChart: BarChartCondensed,
  HorizontalBarChart,
  RadarChart,
}
function isShare(type: ChartName) {
  return type === 'PieChart' || type === 'RadialChart' || type === 'SingleStackedBarChart'
}

function Plot({ type, chart }: { type: ChartName; chart: ChartData }) {
  const { labels, series, select } = chart
  const style = { customPalette: palette, isAnimationActive: false }
  const onClick = select ? (_row: unknown, index: number) => select(index) : undefined
  const [first, second] = series
  if (type === 'ScatterChart') {
    const points = labels.map((label, i) => ({
      name: label,
      x: second ? first.values[i] : i + 1,
      y: (second ?? first).values[i],
    }))
    return (
      <ScatterChart
        {...style}
        data={[{ name: chart.scope, data: points }]}
        xAxisDataKey="x"
        yAxisDataKey="y"
        xAxisLabel={second ? first.name : '序号'}
        yAxisLabel={(second ?? first).name}
        onClick={select && ((_point, _name, _dataset, index) => select(index))}
      />
    )
  }
  if (isShare(type)) {
    if (!first.values.some(Boolean)) return <Empty text={first.name + '均为 0，暂无占比'} />
    // Pie and radial charts sort by value and filter hidden slices before emitting clicks.
    const data = labels.map((category, index) => ({ category, value: first.values[index], index }))
    const props = { ...style, data, categoryKey: 'category', dataKey: 'value' } as const
    if (type === 'SingleStackedBarChart') return <SingleStackedBar {...props} />
    const pick = select && ((row: (typeof data)[number]) => select(row.index))
    return type === 'PieChart' ? (
      <PieChart {...props} onClick={pick} />
    ) : (
      <RadialChart {...props} onClick={pick} />
    )
  }

  const data = labels.map((category, i) => ({
    category,
    ...Object.fromEntries(series.map((s) => [s.name, s.values[i]])),
  }))
  const props = { ...style, data, categoryKey: 'category' as const, height: 280, onClick }
  if (type === 'LineChart') return <LineChartCondensed {...props} variant="linear" showDots />
  const Component = multi[type]
  return <Component {...props} />
}

function Values({ chart }: { chart: ChartData }) {
  return (
    <Table>
      <TableHeader>
        <TableRow>
          <TableHead>项目</TableHead>
          {chart.series.map((s) => (
            <TableHead key={s.name}>
              {s.name}（{chart.unit}）
            </TableHead>
          ))}
        </TableRow>
      </TableHeader>
      <TableBody>
        {chart.labels.map((label, index) => (
          <TableRow key={index}>
            <TableCell>
              {chart.select ? (
                <button className="name" onClick={() => chart.select?.(index)}>
                  {label}
                </button>
              ) : (
                label
              )}
            </TableCell>
            {chart.series.map((s) => (
              <TableCell key={s.name}>{s.formatted?.[index] ?? s.values[index]}</TableCell>
            ))}
          </TableRow>
        ))}
      </TableBody>
    </Table>
  )
}

export function ChartPanel({
  initial,
  data,
  children,
}: {
  initial: ChartName
  data: ChartData
  children?: ReactNode
}) {
  const [type, setType] = useState(initial)
  const [table, setTable] = useState(false)
  if (!data.labels.length) return <Empty />

  const displayed = isShare(type)
    ? data.series.slice(0, 1)
    : type === 'ScatterChart'
      ? data.series.slice(0, 2)
      : data.series
  const title = displayed.map((s) => s.name).join(' / ')
  return (
    <section className="chart-panel" aria-label={title + ' · ' + chartTypes[type]}>
      <div className="chart-toolbar">
        <div>
          <strong>{title}</strong>
          <small>
            {data.scope} · 单位为{data.unit}
          </small>
        </div>
        <Select
          size="sm"
          value={type}
          onValueChange={(value) => {
            setType(value as ChartName)
            setTable(false)
          }}
        >
          <SelectTrigger aria-label="图表类型">
            <SelectValue />
          </SelectTrigger>
          <SelectContent>
            {chartNames.map((name) => (
              <SelectItem key={name} value={name}>
                {chartTypes[name]}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
        <Button size="small" variant="secondary" onClick={() => setTable(!table)}>
          {table ? '查看图表' : '切回表格'}
        </Button>
      </div>
      {table ? (children ?? <Values chart={data} />) : <Plot type={type} chart={data} />}
    </section>
  )
}
