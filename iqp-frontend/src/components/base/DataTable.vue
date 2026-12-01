<template>
  <el-table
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
          <div class="dt-slot-content" :class="{ 'dt-slot-ellipsis': col.ellipsis }">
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
      :width="actionsWidth"
      :min-width="actionsMinWidth"
      :align="actionsAlign"
      :fixed="actionsFixed"
    >
      <template #default="scope">
        <div class="table-actions">
          <slot name="actions" :row="scope.row" :index="scope.$index" />
        </div>
      </template>
    </el-table-column>
  </el-table>
</template>

<script setup>
import { computed, useSlots } from 'vue'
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

const normalizedColumns = computed(() =>
  props.columns.map((col, index) => {
    const { slot, key, ...attrs } = col
    let slotName = slot || (col.prop && slots[`cell-${col.prop}`] ? `cell-${col.prop}` : null)
    if (slotName && !slots[slotName] && slots[`cell-${slotName}`]) {
      slotName = `cell-${slotName}`
    }
    return {
      key: key || col.prop || col.label || `column-${index}`,
      slot: slotName,
      ellipsis: attrs.showOverflowTooltip === true,
      headerTip: col.headerTip || null,
      attrs
    }
  })
)
</script>
