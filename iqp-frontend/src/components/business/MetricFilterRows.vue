<template>
  <div class="filter-panel">
    <div class="filter-head">
      <span class="filter-title">{{ title }}</span>
      <AppButton link type="primary" size="small" :disabled="disabled"
        @click="filters.push({ dim: '', op: '=', value: '' })">＋ 添加筛选</AppButton>
    </div>
    <div v-if="!filters.length" class="filter-empty">{{ disabled ? emptyDisabled : emptyText }}</div>
    <div v-for="(f, i) in filters" :key="i" class="filter-row">
      <AppSelect v-model="f.dim" :options="dimOptions" filterable size="small" width="160px"
        placeholder="维度" :disabled="disabled" />
      <AppSelect v-model="f.op" :options="opOptions" size="small" width="96px" :clearable="false" />
      <AppInput v-model="f.value" size="small" class="filter-value" placeholder="值（IN 用逗号分隔）" />
      <AppButton link type="danger" size="small" @click="filters.splice(i, 1)">删除</AppButton>
    </div>
    <div v-if="tip" class="filter-tip">{{ tip }}</div>
  </div>
</template>

<script setup>
import { AppButton, AppInput, AppSelect } from '@/components/base'

defineProps({
  title: { type: String, required: true },
  filters: { type: Array, required: true },
  dimOptions: { type: Array, default: () => [] },
  disabled: Boolean,
  emptyText: { type: String, default: '暂未设置，按全量数据统计' },
  emptyDisabled: { type: String, default: '先选择语义模型后再添加筛选' },
  tip: { type: String, default: '' }
})

const opOptions = ['=', '!=', '>=', '<=', '>', '<', 'LIKE', 'IN'].map(op => ({ label: op, value: op }))
</script>

<style scoped>
.filter-panel {
  border: 1px solid var(--color-border);
  border-radius: 8px;
  background: #ffffff;
  padding: 10px 12px 12px;
}

.filter-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
  margin-bottom: 8px;
}

.filter-title {
  font-size: 13px;
  font-weight: 600;
  color: var(--color-text);
}

.filter-empty {
  font-size: 12px;
  color: var(--color-slate);
  padding: 2px 0 4px;
}

.filter-row {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
  flex-wrap: wrap;
}

.filter-value {
  flex: 1;
  min-width: 140px;
}

.filter-tip {
  margin-top: 2px;
  font-size: 12px;
  line-height: 1.6;
  color: var(--color-slate);
}
</style>
