<template>
  <el-button v-bind="mergedAttrs" :loading="loading" :disabled="disabled">
    <slot />
  </el-button>
</template>

<script setup>
import { computed, useAttrs } from 'vue'

defineOptions({ inheritAttrs: false })

const props = defineProps({
  type: { type: String, default: '' },
  size: { type: String, default: 'small' },
  link: Boolean,
  text: Boolean,
  plain: Boolean,
  round: Boolean,
  loading: Boolean,
  disabled: Boolean
})

const attrs = useAttrs()

const mergedAttrs = computed(() => {
  const merged = {
    ...attrs,
    size: props.size,
    link: props.link,
    text: props.text,
    plain: props.plain,
    round: props.round
  }
  if (props.type) merged.type = props.type
  return merged
})
</script>
