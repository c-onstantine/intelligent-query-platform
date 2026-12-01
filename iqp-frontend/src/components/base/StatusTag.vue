<template>
  <el-tag size="small" :type="resolvedType" disable-transitions>
    {{ resolvedText }}
  </el-tag>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  value: { type: [String, Number, Boolean], default: null },
  map: { type: Object, default: null },
  text: { type: String, default: '' },
  type: { type: String, default: '' }
})

const mapped = computed(() => (props.map ? props.map[props.value] : null))

const resolvedText = computed(() => {
  if (props.text) return props.text
  if (mapped.value && typeof mapped.value === 'object') return mapped.value.text
  if (props.value == null || props.value === '') return '—'
  return String(props.value)
})

const resolvedType = computed(() => {
  if (props.type) return props.type
  if (mapped.value && typeof mapped.value === 'object') return mapped.value.type || 'info'
  return mapped.value || 'info'
})
</script>
