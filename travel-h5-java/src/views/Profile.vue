<template>
  <div class="profile-container">
    <van-nav-bar title="我的" />

    <div class="user-info">
      <van-image :src="userAvatar" round class="avatar" />
      <div class="user-details">
        <h2 class="user-name">{{ userName }}</h2>
        <p class="user-desc">欢迎使用智能旅游助手</p>
      </div>
    </div>

    <!-- 历史行程 -->
    <div class="menu-section">
      <h3 class="menu-title">我的历史行程</h3>
      <van-cell-group>
        <van-cell
          v-for="p in trips"
          :key="p.planId"
          :title="`${p.city} · ${p.days}天`"
          :label="`预算 ¥${p.budget}  ·  ${formatTime(p.createdAt)}`"
          is-link
          :value="p.planId"
          @click="viewTrip(p)"
        />
        <van-empty v-if="trips.length === 0" description="还没有行程，去首页生成一份吧～" />
      </van-cell-group>
    </div>

    <!-- 快捷入口 -->
    <div class="menu-section">
      <h3 class="menu-title">快捷入口</h3>
      <van-cell-group>
        <van-cell title="AI 对话" is-link icon="chat-o" to="/chat" />
        <van-cell title="新建行程" is-link icon="add-o" to="/" />
      </van-cell-group>
    </div>

    <!-- 关于 -->
    <div class="menu-section">
      <h3 class="menu-title">关于</h3>
      <van-cell-group>
        <van-cell title="关于我们" is-link @click="aboutDialogVisible = true" />
        <van-cell title="版本信息" value="v3.0" />
        <van-cell title="退出登录" is-link icon="logout" @click="logout" />
      </van-cell-group>
    </div>

    <van-dialog v-model:show="aboutDialogVisible" title="关于我们" show-cancel-button>
      <div class="about-content">
        <p><strong>智能旅游助手 v3.0</strong></p>
        <p class="mt-2">基于大模型 + RAG + Function Calling 的全栈 AI 应用</p>
        <p class="mt-2">Spring Boot 4 · Spring AI 2.0 · Vue 3 · Vant · MyBatis-Plus</p>
        <p class="mt-4 text-center">© 2026 智能旅游助手</p>
      </div>
    </van-dialog>
  </div>
</template>

<script setup>
import { ref, onMounted } from 'vue'
import { useRouter } from 'vue-router'
import { get, clearAuth } from '../utils/request'
import { showToast } from 'vant'

const userAvatar = 'https://img.yzcdn.cn/vant/cat.jpeg'
const router = useRouter()
let storedUser = {}
try {
    storedUser = JSON.parse(localStorage.getItem('user') || '{}')
} catch (e) {
    storedUser = {}
}
const userName = ref(storedUser.nickname || storedUser.username || '用户')
const trips = ref([])
const aboutDialogVisible = ref(false)

const formatTime = (iso) => {
    if (!iso) return ''
    const d = new Date(iso)
    return `${d.getMonth() + 1}/${d.getDate()} ${d.getHours().toString().padStart(2, '0')}:${d.getMinutes().toString().padStart(2, '0')}`
}

const viewTrip = (trip) => {
    // 简化处理：跳到 detail 页面时重新生成（或后续可加只读视图）
    router.push({
        path: '/detail',
        query: { city: trip.city, days: trip.days, budget: trip.budget }
    })
}

const loadTrips = async () => {
    try {
        trips.value = (await get('plans')) || []
    } catch (e) {
        showToast('历史行程加载失败')
    }
}

const logout = () => {
    clearAuth()
    showToast('已退出登录')
    router.replace('/login')
}

onMounted(loadTrips)
</script>

<style scoped>
.profile-container { padding-bottom: 50px; }
.user-info { display: flex; align-items: center; padding: 30px 20px; background: linear-gradient(135deg, #1989fa 0%, #36cbcb 100%); color: white; }
.avatar { width: 80px; height: 80px; border: 3px solid rgba(255, 255, 255, 0.3); }
.user-details { margin-left: 20px; }
.user-name { font-size: 20px; font-weight: 600; margin-bottom: 5px; }
.user-desc { font-size: 14px; opacity: 0.9; }
.menu-section { margin-top: 15px; background-color: white; border-radius: 12px; margin: 15px 10px 0; overflow: hidden; }
.menu-title { font-size: 14px; color: #646566; padding: 12px 15px; border-bottom: 1px solid #f0f0f0; }
.about-content { text-align: center; line-height: 1.6; }
.mt-2 { margin-top: 8px; }
.mt-4 { margin-top: 16px; }
.text-center { text-align: center; }
</style>