<script setup lang="ts">
import zhCn from 'element-plus/es/locale/lang/zh-cn'
import ConfirmHost from '@/components/ConfirmHost.vue'
</script>

<template>
  <el-config-provider :locale="zhCn">
    <router-view />
    <ConfirmHost />
  </el-config-provider>
</template>
