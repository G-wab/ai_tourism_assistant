<template>
  <div class="login-page">
    <div class="login-header">
      <h1>智能旅游助手</h1>
      <p>{{ isRegister ? '创建账号，保存你的行程与对话' : '登录后继续规划你的旅程' }}</p>
    </div>

    <div class="login-card">
      <div class="mode-tabs">
        <span :class="{ active: !isRegister }" @click="switchMode(false)">登录</span>
        <span :class="{ active: isRegister }" @click="switchMode(true)">注册</span>
      </div>

      <van-field
        v-model="form.username"
        label="用户名"
        placeholder="3-30位字母、数字或下划线"
        clearable
        maxlength="30"
      />
      <van-field
        v-if="isRegister"
        v-model="form.nickname"
        label="昵称"
        placeholder="选填"
        clearable
        maxlength="50"
      />
      <van-field
        v-model="form.password"
        type="password"
        label="密码"
        :placeholder="isRegister ? '6-64位密码' : '请输入密码'"
        clearable
        maxlength="64"
        @keyup.enter="submit"
      />

      <van-button
        class="submit-btn"
        type="primary"
        block
        round
        :loading="loading"
        loading-text="处理中..."
        @click="submit"
      >
        {{ isRegister ? '注册并登录' : '登录' }}
      </van-button>

      <div class="mode-tip">
        <span v-if="!isRegister">还没有账号？<a @click="switchMode(true)">立即注册</a></span>
        <span v-else>已有账号？<a @click="switchMode(false)">返回登录</a></span>
      </div>
    </div>
  </div>
</template>

<script setup>
import { reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { showToast } from 'vant'
import { post } from '../utils/request'

const router = useRouter()
const route = useRoute()
const isRegister = ref(false)
const loading = ref(false)
const form = reactive({
  username: '',
  nickname: '',
  password: ''
})

const switchMode = (register) => {
  isRegister.value = register
  form.nickname = ''
}

const submit = async () => {
  if (loading.value) return
  const username = form.username.trim()
  if (!/^[A-Za-z0-9_]{3,30}$/.test(username)) {
    showToast('用户名需为3-30位字母、数字或下划线')
    return
  }
  if (!form.password || form.password.length < 6 || form.password.length > 64) {
    showToast('密码长度需为6-64位')
    return
  }
  loading.value = true
  try {
    if (isRegister.value) {
      await post('auth/register', {
        username,
        password: form.password,
        nickname: form.nickname.trim() || undefined
      })
    }
    const result = await post('auth/login', { username, password: form.password })
    localStorage.setItem('token', result.token)
    localStorage.setItem('user', JSON.stringify(result.user || {}))
    localStorage.removeItem('sessionId')
    showToast(isRegister.value ? '注册成功' : '登录成功')
    const redirect = typeof route.query.redirect === 'string' ? route.query.redirect : '/'
    router.replace(redirect.startsWith('/login') ? '/' : redirect)
  } catch (e) {
    showToast(e.message || '操作失败，请稍后重试')
  } finally {
    loading.value = false
  }
}
</script>

<style scoped>
.login-page {
  min-height: 100vh;
  padding: 64px 20px 32px;
  box-sizing: border-box;
  background: linear-gradient(180deg, #e8f3ff 0%, #f7f8fa 45%, #ffffff 100%);
}
.login-header {
  text-align: center;
  margin-bottom: 28px;
}
.login-header h1 {
  margin: 0 0 10px;
  font-size: 26px;
  color: #1989fa;
}
.login-header p {
  margin: 0;
  font-size: 14px;
  color: #969799;
}
.login-card {
  max-width: 420px;
  margin: 0 auto;
  padding: 20px 16px 18px;
  background: #fff;
  border-radius: 14px;
  box-shadow: 0 6px 20px rgba(25, 137, 250, 0.08);
}
.mode-tabs {
  display: flex;
  gap: 28px;
  margin-bottom: 16px;
  padding: 0 4px;
  font-size: 17px;
  color: #969799;
}
.mode-tabs span {
  padding-bottom: 8px;
  cursor: pointer;
  border-bottom: 2px solid transparent;
}
.mode-tabs span.active {
  color: #1989fa;
  font-weight: 600;
  border-bottom-color: #1989fa;
}
.submit-btn {
  margin-top: 22px;
}
.mode-tip {
  margin-top: 16px;
  text-align: center;
  font-size: 13px;
  color: #969799;
}
.mode-tip a {
  color: #1989fa;
  cursor: pointer;
}
</style>
