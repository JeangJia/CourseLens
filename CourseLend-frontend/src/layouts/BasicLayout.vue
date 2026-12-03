<script setup lang="ts">
import { computed, onMounted, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { getHealth } from '@/api/system'
import { useUserStore } from '@/stores/user'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const dbStatus = ref<'UP' | 'DOWN' | 'UNKNOWN'>('UNKNOWN')
const aiStatus = ref<'UP' | 'DOWN' | 'UNKNOWN'>('UNKNOWN')

const roleText = computed(() => (userStore.user?.role === 'ADMIN' ? '管理员' : '学生'))

onMounted(async () => {
  try {
    const health = await getHealth()
    dbStatus.value = health.database === 'UP' ? 'UP' : 'DOWN'
    aiStatus.value = health.aiService === 'UP' ? 'UP' : 'DOWN'
  } catch {
    dbStatus.value = 'DOWN'
    aiStatus.value = 'DOWN'
  }
})

function onCommand(command: string) {
  if (command === 'logout') {
    userStore.logout()
    ElMessage.success('已退出登录')
    router.replace('/login')
  }
}
</script>

<template>
  <el-container class="layout">
    <el-aside width="220px" class="aside">
      <div class="brand">
        <span class="brand-mark">课镜</span>
        <span class="brand-name">CourseLens</span>
      </div>
      <el-menu :default-active="route.path" router class="menu">
        <el-menu-item index="/dashboard">工作台</el-menu-item>
        <el-menu-item index="/videos">视频库</el-menu-item>
        <el-menu-item index="/tasks">任务中心</el-menu-item>
      </el-menu>
      <div class="aside-footer">骨架阶段 · AI 未接入</div>
    </el-aside>

    <el-container>
      <el-header class="header">
        <span class="page-title">{{ route.meta.title || '' }}</span>
        <div class="header-right">
          <el-tag :type="dbStatus === 'UP' ? 'success' : 'danger'" size="small" effect="light">
            数据库 {{ dbStatus }}
          </el-tag>
          <el-tag :type="aiStatus === 'UP' ? 'success' : 'info'" size="small" effect="light">
            AI {{ aiStatus }}
          </el-tag>
          <el-dropdown @command="onCommand">
            <span class="user-entry">
              {{ userStore.user?.username || '未登录' }}
              <el-tag size="small" effect="plain">{{ roleText }}</el-tag>
            </span>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item command="logout">退出登录</el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </el-header>
      <el-main class="main">
        <router-view />
      </el-main>
    </el-container>
  </el-container>
</template>

<style scoped>
.layout {
  height: 100%;
}

.aside {
  display: flex;
  flex-direction: column;
  background: #101a2b;
  color: #c9d4e3;
}

.brand {
  display: flex;
  align-items: baseline;
  gap: 8px;
  padding: 22px 20px 18px;
}

.brand-mark {
  font-size: 20px;
  font-weight: 700;
  color: #fff;
  letter-spacing: 2px;
}

.brand-name {
  font-size: 13px;
  color: #6b7f9b;
}

.menu {
  flex: 1;
  border-right: none;
  background: transparent;
}

.menu :deep(.el-menu-item) {
  color: #c9d4e3;
}

.menu :deep(.el-menu-item.is-active) {
  color: #fff;
  background: rgba(64, 158, 255, 0.16);
}

.aside-footer {
  padding: 16px 20px;
  font-size: 12px;
  color: #4d6180;
}

.header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  background: #fff;
  border-bottom: 1px solid #e8edf3;
}

.page-title {
  font-size: 16px;
  font-weight: 600;
}

.header-right {
  display: flex;
  align-items: center;
  gap: 14px;
}

.user-entry {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  font-size: 13px;
  color: #4a5568;
  cursor: pointer;
  outline: none;
}

.main {
  padding: 20px;
}
</style>
