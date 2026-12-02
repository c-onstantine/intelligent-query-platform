<template>
  <el-table
    ref="tableRef"
    v-bind="$attrs"
    :data="data"
    :border="border"
    :row-key="rowKey || undefined"
    :size="size"
    :height="height"
    :max-height="maxHeight"
    :highlight-current-row="highlightCurrentRow"
    :empty-text="emptyText"
  >
    <template v-for="col in normalizedColumns" :key="col.key">
      <el-table-column v-if="col.slot" v-bind="col.attrs">
        <template #header>
          <span>{{ col.attrs.label }}<FieldTip v-if="col.headerTip" :content="col.headerTip" /></span>
        </template>
        <template #default="scope">
          <div
            v-overflow-title
            class="dt-slot-content"
            :class="{ 'dt-slot-ellipsis': col.ellipsis }"
          >
            <slot :name="col.slot" :row="scope.row" :index="scope.$index" />
          </div>
        </template>
      </el-table-column>
      <el-table-column v-else v-bind="col.attrs">
        <template v-if="col.headerTip" #header>
          <span>{{ col.attrs.label }}<FieldTip :content="col.headerTip" /></span>
        </template>
      </el-table-column>
    </template>
    <el-table-column
      v-if="$slots.actions"
      label="操作"
      :width="actionsColumnWidth"
      :min-width="actionsMinWidth"
      :align="actionsAlign"
      :fixed="actionsFixed"
    >
      <template #default="scope">
        <div class="table-actions" :class="`table-actions--${actionsAlign}`">
          <slot name="actions" :row="scope.row" :index="scope.$index" />
        </div>
      </template>
    </el-table-column>
  </el-table>
</template>

<script setup>
import { computed, nextTick, onMounted, onUpdated, ref, useSlots } from 'vue'
import FieldTip from './FieldTip.vue'

defineOptions({ inheritAttrs: false })

const props = defineProps({
  data: { type: Array, default: () => [] },
  columns: { type: Array, default: () => [] },
  rowKey: { type: [String, Function], default: 'id' },
  border: { type: Boolean, default: true },
  size: { type: String, default: undefined },
  height: { type: [String, Number], default: undefined },
  maxHeight: { type: [String, Number], default: undefined },
  highlightCurrentRow: Boolean,
  emptyText: { type: String, default: '暂无数据' },
  actionsWidth: { type: [String, Number], default: undefined },
  actionsMinWidth: { type: [String, Number], default: undefined },
  actionsAlign: { type: String, default: 'center' },
  actionsFixed: { type: [String, Boolean], default: 'right' }
})

const slots = useSlots()
const tableRef = ref(null)
const measuredActionsWidth = ref(0)

const normalizedColumns = computed(() =>
  props.columns.map((col, index) => {
    const { slot, key, headerTip, ...attrs } = col
    let slotName = slot || (col.prop && slots[`cell-${col.prop}`] ? `cell-${col.prop}` : null)
    if (slotName && !slots[slotName] && slots[`cell-${slotName}`]) {
      slotName = `cell-${slotName}`
    }
    // 纯文本列默认单行省略 + 悬浮查看全文；显式传 showOverflowTooltip: false 可关闭
    if (!slotName && attrs.showOverflowTooltip === undefined) {
      attrs.showOverflowTooltip = true
    }
    return {
      key: key || col.prop || col.label || `column-${index}`,
      slot: slotName,
      ellipsis: attrs.showOverflowTooltip === true || attrs.ellipsis === true,
      headerTip: headerTip || null,
      attrs
    }
  })
)

// 操作列宽度：配置值作为下限，再按按钮实际内容自动撑开，避免按钮换行/被截断
const actionsColumnWidth = computed(() => {
  const base = Number(props.actionsWidth) || 0
  const measured = measuredActionsWidth.value
  const width = Math.max(base, measured)
  return width > 0 ? width : undefined
})

/** 操作按钮的自然宽度（按钮不换行、不收缩，按子元素实测） */
function naturalWidth(cell) {
  const items = Array.from(cell.children)
  if (!items.length) return 0
  const style = getComputedStyle(cell)
  const gap = parseFloat(style.columnGap || style.gap) || 0
  let width = gap * Math.max(items.length - 1, 0)
  for (const item of items) {
    const itemStyle = getComputedStyle(item)
    width += item.getBoundingClientRect().width
    width += parseFloat(itemStyle.marginLeft) || 0
    width += parseFloat(itemStyle.marginRight) || 0
  }
  return width
}

function measureActions() {
  const root = tableRef.value?.$el
  if (!root) return
  let max = 0
  root.querySelectorAll('.table-actions').forEach((cell) => {
    max = Math.max(max, naturalWidth(cell))
  })
  if (!max) return
  // .el-table .cell 左右各 12px 内边距 + 边框余量
  const next = Math.ceil(max) + 26
  if (Math.abs(next - measuredActionsWidth.value) > 1) {
    measuredActionsWidth.value = next
  }
}

let measureScheduled = false
function scheduleMeasure() {
  if (measureScheduled) return
  measureScheduled = true
  nextTick(() => {
    measureScheduled = false
    measureActions()
  })
}

onMounted(scheduleMeasure)
onUpdated(scheduleMeasure)

// 省略的文本在悬浮时用原生 title 展示全文（Element Plus 的 tooltip 无法感知内层 div 的溢出）
const vOverflowTitle = {
  mounted(el) {
    el.__dtShowTitle = () => {
      if (el.scrollWidth > el.clientWidth + 1) {
        const text = el.textContent?.trim()
        if (text) el.title = text
      } else {
        el.removeAttribute('title')
      }
    }
    el.addEventListener('mouseenter', el.__dtShowTitle)
  },
  unmounted(el) {
    el.removeEventListener('mouseenter', el.__dtShowTitle)
    delete el.__dtShowTitle
  }
}
</script>
