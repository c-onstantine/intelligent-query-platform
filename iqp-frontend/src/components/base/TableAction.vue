<template>
  <el-button v-bind="$attrs" link :type="type" size="small">
    <slot />
  </el-button>
</template>

<script setup>
defineOptions({ inheritAttrs: false })

defineProps({
  type: { type: String, default: 'primary' }
})
</script>
