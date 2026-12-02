<template>
  <div class="code-block">
    <div v-if="label" class="code-head" :class="tone">
      <span>{{ label }}</span>
      <button v-if="code && copyable" class="code-copy" type="button" @click="copy">
        {{ copied ? '已复制' : '复制' }}
      </button>
    </div>
    <pre :style="bodyStyle">{{ code || empty }}</pre>
    <button
      v-if="!label && code && copyable"
      class="code-copy code-copy--floating"
      type="button"
      @click="copy"
    >
      {{ copied ? '已复制' : '复制' }}
    </button>
  </div>
</template>

<script setup>
import { computed, ref } from 'vue'
import { ElMessage } from 'element-plus'

const props = defineProps({
  code: { type: String, default: '' },
  label: { type: String, default: null },
  tone: { type: String, default: null },
  copyable: { type: Boolean, default: true },
  maxHeight: { type: String, default: null },
  minHeight: { type: String, default: null },
  empty: { type: String, default: '（无）' }
})

const copied = ref(false)
let timer = null

async function copy() {
  if (!props.code) return
  try {
    await navigator.clipboard.writeText(props.code)
    copied.value = true
    ElMessage.success('已复制')
  } catch (e) {
    ElMessage.error('复制失败，请手动选择复制')
    return
  }
  clearTimeout(timer)
  timer = setTimeout(() => { copied.value = false }, 1500)
}

const bodyStyle = computed(() => ({
  ...(props.maxHeight ? { maxHeight: props.maxHeight } : {}),
  ...(props.minHeight ? { minHeight: props.minHeight } : {})
}))
</script>

<style scoped>
.code-block {
  position: relative;
  margin: 8px 0;
}

.code-head {
  display: flex;
  justify-content: space-between;
  align-items: center;
  font-size: 12px;
  color: var(--color-slate);
  margin-bottom: 4px;
}

.code-head.ok {
  color: var(--el-color-success-dark-2);
}

.code-head.bad {
  color: var(--el-color-danger);
}

.code-copy {
  border: none;
  background: transparent;
  font-size: 12px;
  color: var(--color-slate);
  cursor: pointer;
  padding: 2px 6px;
  border-radius: 4px;
  transition: color var(--duration-fast) var(--ease-out), background-color var(--duration-fast) var(--ease-out);
}

.code-copy:hover {
  color: var(--color-corporate-blue);
  background: var(--color-primary-tint);
}

.code-copy:focus-visible {
  outline: 2px solid var(--color-action-blue);
  outline-offset: 2px;
}

.code-copy--floating {
  position: absolute;
  top: 8px;
  right: 8px;
  opacity: 0;
  background: #ffffff;
  border: 1px solid var(--color-border);
}

.code-block:hover .code-copy--floating {
  opacity: 1;
}

pre {
  background: var(--color-slate-mist);
  border: 1px solid var(--color-border);
  padding: 10px 12px;
  border-radius: var(--radius-buttons);
  font-family: var(--font-mono);
  font-size: 12px;
  line-height: 1.6;
  color: var(--color-text);
  white-space: pre-wrap;
  word-break: break-all;
  margin: 0;
  overflow: auto;
}
</style>