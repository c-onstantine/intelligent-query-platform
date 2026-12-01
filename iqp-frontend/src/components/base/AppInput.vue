<template>
  <el-input
    v-bind="$attrs"
    :model-value="modelValue"
    :placeholder="placeholder"
    :clearable="clearable"
    :type="type"
    :rows="rows"
    :maxlength="maxlength"
    :disabled="disabled"
    :size="size"
    :style="width ? { width } : undefined"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <template v-for="(_, name) in $slots" #[name]="scope">
      <slot :name="name" v-bind="scope || {}" />
    </template>
  </el-input>
</template>

<script setup>
defineOptions({ inheritAttrs: false })

defineProps({
  modelValue: { type: [String, Number], default: '' },
  placeholder: { type: String, default: '' },
  clearable: { type: Boolean, default: true },
  type: { type: String, default: 'text' },
  rows: { type: Number, default: 3 },
  maxlength: { type: [String, Number], default: undefined },
  disabled: Boolean,
  size: { type: String, default: 'default' },
  width: { type: String, default: '' }
})

const emit = defineEmits(['update:modelValue'])
</script>
