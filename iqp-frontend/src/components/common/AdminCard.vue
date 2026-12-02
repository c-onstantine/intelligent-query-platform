<template>
  <div class="page-card">
    <div class="card-head">
      <h3 class="card-title">{{ title }}</h3>
      <div v-if="$slots.actions" class="card-actions">
        <slot name="actions" />
      </div>
    </div>
    <el-alert
      v-if="note"
      type="info"
      :closable="false"
      show-icon
      :title="note"
      class="card-note"
    />
    <slot />
    <div v-if="$slots.hint" class="hint">
      <slot name="hint" />
    </div>
  </div>
</template>

<script setup>
defineProps({
  title: { type: String, required: true },
  note: { type: String, default: null }
})
</script>

<style scoped>
.card-actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.card-note {
  margin-bottom: 12px;
}
</style>