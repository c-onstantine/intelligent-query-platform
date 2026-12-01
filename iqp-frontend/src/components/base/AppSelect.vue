<template>
  <el-select
    v-bind="$attrs"
    :model-value="modelValue"
    :placeholder="placeholder"
    :clearable="clearable"
    :filterable="filterable"
    :disabled="disabled"
    :multiple="multiple"
    :size="size"
    :style="width ? { width } : undefined"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <template v-for="opt in normalizedOptions" :key="opt.key">
      <el-option-group v-if="opt.group" :label="opt.label">
        <el-option
          v-for="item in opt.options"
          :key="item.value"
          :label="item.label"
          :value="item.value"
          :disabled="item.disabled"
        />
      </el-option-group>
      <el-option
        v-else
        :label="opt.label"
        :value="opt.value"
        :disabled="opt.disabled"
      />
    </template>
  </el-select>
</template>

<script setup>
import { computed } from 'vue'

defineOptions({ inheritAttrs: false })

const props = defineProps({
  modelValue: { type: [String, Number, Array], default: null },
  options: { type: Array, default: () => [] },
  placeholder: { type: String, default: '请选择' },
  clearable: { type: Boolean, default: true },
  filterable: { type: Boolean, default: false },
  disabled: Boolean,
  multiple: Boolean,
  size: { type: String, default: 'default' },
  width: { type: String, default: '' }
})

const emit = defineEmits(['update:modelValue'])

const normalizedOptions = computed(() =>
  props.options.map((opt, index) => {
    if (Array.isArray(opt.options)) {
      return { ...opt, group: true, key: `group-${opt.value ?? opt.label ?? index}` }
    }
    return { ...opt, group: false, key: opt.value ?? `option-${index}` }
  })
)
</script>
