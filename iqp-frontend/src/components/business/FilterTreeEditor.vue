<template>
  <div class="tree-node" :class="{ group: node.type === 'group' }">
    <!-- 条件组 -->
    <template v-if="node.type === 'group'">
      <div class="group-head">
        <el-radio-group v-model="node.logic" size="small">
          <el-radio-button value="AND">且</el-radio-button>
          <el-radio-button value="OR">或</el-radio-button>
        </el-radio-group>
        <span class="group-actions">
          <AppButton link type="primary" @click="addCondition">+ 条件</AppButton>
          <AppButton link type="primary" @click="addGroup">+ 条件组</AppButton>
          <AppButton v-if="!isRoot" link type="danger" @click="$emit('remove')">删除组</AppButton>
        </span>
      </div>
      <div v-if="!node.children?.length" class="empty-hint">请添加子条件</div>
      <div class="children">
        <FilterTreeEditor
          v-for="(child, i) in node.children"
          :key="i"
          :node="child"
          :field-options="fieldOptions"
          @remove="removeChild(i)"
        />
      </div>
    </template>

    <!-- 单条件 -->
    <div v-else class="condition-row">
      <AppSelect v-if="fieldOptions.length" v-model="node.field" :options="fieldOptions"
        size="small" width="150px" filterable allow-create placeholder="字段名" />
      <AppInput v-else v-model="node.field" placeholder="字段名" size="small" width="150px" />
      <AppSelect v-model="node.op" :options="opOptions" size="small" width="118px" :clearable="false" />
      <AppInput
        v-if="hasValue"
        v-model="valueText"
        :placeholder="valuePlaceholder"
        size="small"
        class="w-value"
        :type="isQueryOp ? 'textarea' : 'text'"
        :rows="isQueryOp ? 2 : 3"
        :resize="isQueryOp ? 'vertical' : undefined"
      />
      <AppButton link type="danger" @click="$emit('remove')">删除</AppButton>
    </div>
    <div v-if="isQueryOp" class="query-hint">单列 SELECT 子查询，如：SELECT region_id FROM user_region WHERE user_id = ${user.id}</div>
    <div v-if="hasVarHint" class="query-hint">支持系统变量：${user.id} / ${user.username} / ${user.nickname} / ${user.email} / ${user.department}</div>
  </div>
</template>

<script setup>
import { computed } from 'vue'
import { AppButton, AppInput, AppSelect } from '@/components/base'

const props = defineProps({
  node: { type: Object, required: true },
  isRoot: { type: Boolean, default: false },
  /** 可选字段列表，传入后字段名变为下拉选择（仍可手输），为空则退化为输入框 */
  fieldOptions: { type: Array, default: () => [] }
})

defineEmits(['remove'])

const OPS = ['=', '!=', '>', '<', '>=', '<=', 'IN', 'NOT IN', 'LIKE', 'NOT LIKE', 'IS NULL', 'IS NOT NULL', 'IN_QUERY', 'NOT_IN_QUERY']
const ARRAY_OPS = ['IN', 'NOT IN']
const NULL_OPS = ['IS NULL', 'IS NOT NULL']
const QUERY_OPS = ['IN_QUERY', 'NOT_IN_QUERY']

const opOptions = OPS.map(op => ({ label: op, value: op }))

const isArrayOp = computed(() => ARRAY_OPS.includes(props.node.op))
const isQueryOp = computed(() => QUERY_OPS.includes(props.node.op))
const hasValue = computed(() => !NULL_OPS.includes(props.node.op))
const hasVarHint = computed(() => !isQueryOp.value && String(props.node.value || '').includes('${user.'))
const valuePlaceholder = computed(() => {
  if (isQueryOp.value) return 'SELECT region_id FROM user_region WHERE user_id = ${user.id}'
  if (isArrayOp.value) return '多个值用逗号分隔'
  return '值'
})

const valueText = computed({
  get() {
    const v = props.node.value
    if (props.isArrayOp) return Array.isArray(v) ? v.join(',') : (v || '')
    return v == null ? '' : String(v)
  },
  set(text) {
    if (props.isArrayOp) {
      props.node.value = text.split(/[,，]/).map((s) => s.trim()).filter(Boolean)
    } else {
      props.node.value = text
    }
  }
})

function addCondition() {
  props.node.children.push({ type: 'condition', field: '', op: '=', value: '' })
}

function addGroup() {
  props.node.children.push({ type: 'group', logic: 'AND', children: [] })
}

function removeChild(index) {
  props.node.children.splice(index, 1)
}
</script>

<style scoped>
.tree-node.group {
  border: 1px solid var(--color-border);
  border-radius: 6px;
  padding: 8px 10px;
  margin-bottom: 8px;
  background: var(--color-slate-mist);
}
.group-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 8px;
}
.group-actions {
  display: inline-flex;
  gap: 4px;
}
.children {
  margin-left: 14px;
}
.condition-row {
  display: flex;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
}
.w-value {
  flex: 1;
  min-width: 120px;
}
.query-hint {
  font-size: 12px;
  color: var(--color-slate);
  margin: -2px 0 6px;
}
.empty-hint {
  font-size: 12px;
  color: var(--color-slate);
  margin-bottom: 6px;
  margin-left: 14px;
}
</style>
