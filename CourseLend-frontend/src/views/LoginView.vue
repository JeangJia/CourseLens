<script setup lang="ts">
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage } from 'element-plus'
import { useUserStore } from '@/stores/user'

const router = useRouter()
const route = useRoute()
const userStore = useUserStore()

const form = reactive({ username: 'admin', password: 'admin123' })
const loading = ref(false)

async function onSubmit() {
  if (!form.username || !form.password) {
    ElMessage.warning('请输入用户名和密码')
    return
  }
  loading.value = true
  try {
    await userStore.login(form.username, form.password)
    ElMessage.success('登录成功')
    const redirect = (route.query.redirect as string) || '/videos'
    router.replace(redirect)
  } finally {
    loading.value = false
  }
}
</script>

<template>
  <div class="login-page">
    <div class="brand">
      <h1>课镜 CourseLens</h1>
      <p>视频课程学习资料生成平台</p>
    </div>

    <el-card class="login-card" shadow="always">
      <div class="card-title">登录</div>
      <el-form label-position="top" @submit.prevent="onSubmit">
        <el-form-item label="用户名">
          <el-input v-model="form.username" placeholder="admin" @keyup.enter="onSubmit" />
        </el-form-item>
        <el-form-item label="密码">
          <el-input
            v-model="form.password"
            type="password"
            placeholder="admin123"
            show-password
            @keyup.enter="onSubmit"
          />
        </el-form-item>
        <el-button type="primary" class="submit" :loading="loading" @click="onSubmit">
          登录
        </el-button>
      </el-form>
      <div class="hint">演示账号：admin / admin123（学生账号 student / admin123）</div>
    </el-card>
  </div>
</template>

<style scoped>
.login-page {
  height: 100%;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 26px;
  background: radial-gradient(circle at 20% 20%, #1b3358 0%, #0d1626 55%, #080d16 100%);
}

.brand {
  text-align: center;
  color: #fff;
}

.brand h1 {
  margin: 0;
  font-size: 26px;
  letter-spacing: 3px;
}

.brand p {
  margin: 8px 0 0;
  font-size: 13px;
  color: #8ea3c2;
}

.login-card {
  width: 360px;
  border-radius: 10px;
}

.card-title {
  font-size: 16px;
  font-weight: 600;
  margin-bottom: 14px;
}

.submit {
  width: 100%;
}

.hint {
  margin-top: 14px;
  font-size: 12px;
  color: #9aa5b5;
  text-align: center;
}
</style>
