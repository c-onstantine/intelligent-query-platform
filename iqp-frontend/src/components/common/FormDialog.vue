<template>
  <el-dialog
    :model-value="modelValue"
    :title="title"
    :width="width"
    :close-on-click-modal="false"
    @update:model-value="(v) => emit('update:modelValue', v)"
  >
    <slot />
    <template #footer>
      <slot name="footer">
        <AppButton size="default" @click="emit('update:modelValue', false)">{{ cancelText }}</AppButton>
        <AppButton size="default" type="primary" :loading="loading" @click="emit('confirm')">
          {{ confirmText }}
        </AppButton>
      </slot>
    </template>
  </el-dialog>
</template>

<script setup>
import { AppButton } from '@/components/base'

defineProps({
  modelValue: { type: Boolean, default: false },
  title: { type: String, required: true },
  width: { type: String, default: '560px' },
  loading: { type: Boolean, default: false },
  confirmText: { type: String, default: '保存' },
  cancelText: { type: String, default: '取消' }
})

const emit = defineEmits(['update:modelValue', 'confirm'])
</script>
