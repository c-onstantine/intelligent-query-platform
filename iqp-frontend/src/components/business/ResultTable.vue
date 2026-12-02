<template>
  <div v-if="columns.length" class="table-scroll">
    <table class="data">
      <thead>
        <tr><th v-for="c in columns" :key="c">{{ c }}</th></tr>
      </thead>
      <tbody>
        <tr v-for="(row, i) in displayRows" :key="i">
          <td v-for="c in columns" :key="c">{{ formatVal(row[c]) }}</td>
        </tr>
      </tbody>
    </table>
    <div v-if="rows.length > displayRows.length" class="muted">
      仅显示前 {{ displayRows.length }} 行<template v-if="total != null">，共 {{ total }} 行</template>
    </div>
  </div>
</template>

<script setup>
import { computed } from 'vue'

const props = defineProps({
  columns: { type: Array, default: () => [] },
  rows: { type: Array, default: () => [] },
  maxRows: { type: Number, default: 50 },
  total: { type: Number, default: null }
})

const displayRows = computed(() => (props.rows || []).slice(0, props.maxRows))

function formatVal(v) {
  if (v == null) return '—'
  if (typeof v === 'object') return JSON.stringify(v)
  return String(v)
}
</script>