<template>
  <el-tooltip :content="content" placement="top" :show-after="200" :effect="'light'">
    <el-icon class="field-tip"><QuestionFilled /></el-icon>
  </el-tooltip>
</template>

<script setup>
import { QuestionFilled } from '@element-plus/icons-vue'

defineProps({
  content: { type: String, required: true }
})
</script>

<style scoped>
.field-tip {
  cursor: help;
  color: var(--color-slate);
  font-size: 14px;
  margin-left: 2px;
  vertical-align: middle;
  transition: color var(--duration-fast) var(--ease-out);
}
.field-tip:hover {
  color: var(--color-corporate-blue);
}
</style>
