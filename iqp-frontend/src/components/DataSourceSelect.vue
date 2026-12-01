<template>
  <el-select
    :model-value="modelValue"
    :placeholder="placeholder"
    :clearable="clearable"
    :filterable="filterable"
    :style="{ width }"
    @update:model-value="emit('update:modelValue', $event)"
    @change="emit('change', $event)"
  >
    <el-option v-if="includeAuto" label="自动（由 AI 判断）" value="auto" />
    <el-option v-if="includeGlobal" label="全局术语" value="global" />
    <el-option v-for="ds in dataSources" :key="ds.id" :label="ds.name" :value="ds.id" />
  </el-select>
</template>

<script setup>
import { onMounted } from 'vue'
import { useDataSources } from '@/composables/useDataSources'

defineProps({
  modelValue: { type: [String, Number], default: null },
  placeholder: { type: String, default: '选择数据源' },
  clearable: { type: Boolean, default: true },
  filterable: { type: Boolean, default: false },
  width: { type: String, default: '200px' },
  includeAuto: { type: Boolean, default: false },
  includeGlobal: { type: Boolean, default: false }
})

const emit = defineEmits(['update:modelValue', 'change'])
const { dataSources, ensureLoaded } = useDataSources()

onMounted(() => { ensureLoaded() })
</script>