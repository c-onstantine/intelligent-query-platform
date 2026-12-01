<template>
  <div class="pager">
    <el-pagination
      :layout="layout"
      :total="total"
      :page-size="pageSize"
      :current-page="page"
      @current-change="emit('change', $event)"
    />
  </div>
</template>

<script setup>
defineProps({
  total: { type: Number, default: 0 },
  page: { type: Number, default: 1 },
  pageSize: { type: Number, default: 20 },
  layout: { type: String, default: 'total, prev, pager, next' }
})

const emit = defineEmits(['change'])
</script>
