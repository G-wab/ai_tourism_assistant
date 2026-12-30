<template>
    <div class="page-container chat-page">
        <div class="page-header">
            <van-nav-bar title="AI 旅游助手" left-arrow left-text="返回" fixed @click-left="onBack" />
        </div>

        <div class="chat-container" ref="chatContainer">
            <div v-if="messages.length === 0" class="chat-empty">
                <van-empty description="开始和 AI 助手对话吧！" />
                <div class="quick-questions">
                    <div class="quick-title">常见问题</div>
                    <van-tag @click="handleClickTag(q)" v-for="q in quickQuestions" :key="q" size="large" mark class="quick-tag">
                        {{ q }}
                    </van-tag>
                </div>
            </div>
            <div v-else class="message-list">
                <ChatBubble v-for="msg in messages" :key="msg.id" :message="msg" />
                <div class="streaming-indicator" v-if="isStreaming">
                    <van-loading type="spinner" size="20px" />
                    <span>AI 正在思考中...</span>
                </div>
            </div>
        </div>

        <div class="chat-input-area">
            <van-field
                v-model="inputMessage"
                placeholder="输入您的问题..."
                :disabled="isStreaming"
                @keyup.enter="sendMessage"
            >
                <template #button>
                    <van-button @click="sendMessage" type="primary" size="small" :disabled="!inputMessage.trim()">
                        发送
                    </van-button>
                </template>
            </van-field>
            <div class="session-bar">
                <van-button size="mini" plain @click="newSession">新建会话</van-button>
                <span class="session-id">Session: {{ sessionId.slice(0, 8) }}</span>
                <van-button size="mini" plain @click="showHistory = true">历史</van-button>
            </div>
        </div>

        <!-- 历史会话弹层 -->
        <van-popup v-model:show="showHistory" position="bottom" round>
            <div class="history-panel">
                <div class="section-title">历史会话</div>
                <van-cell-group>
                    <van-cell
                        v-for="s in sessions"
                        :key="s.sessionId"
                        :title="s.title || s.sessionId.slice(0, 8)"
                        :label="formatTime(s.updatedAt)"
                        is-link
                        @click="switchSession(s.sessionId)"
                    />
                    <van-empty v-if="sessions.length === 0" description="暂无历史会话" />
                </van-cell-group>
            </div>
        </van-popup>
    </div>
</template>

<script setup>
import { ref, onMounted, nextTick } from 'vue'
import { useRouter, useRoute } from 'vue-router'
import { fetchStream, get } from '../utils/request'
import { showToast } from 'vant'
import ChatBubble from '../components/ChatBubble.vue'

const router = useRouter()
const route = useRoute()
const chatContainer = ref(null)
const scrollToBottom = () => nextTick(() => {
    if (chatContainer.value) chatContainer.value.scrollTop = chatContainer.value.scrollHeight
})

const sessionId = ref(localStorage.getItem('sessionId') || 's-' + Date.now())
localStorage.setItem('sessionId', sessionId.value)

const messages = ref([])
const inputMessage = ref('')
const isStreaming = ref(false)
const sessions = ref([])
const showHistory = ref(false)

const quickQuestions = ref([
    '北京有哪些必去的景点？',
    '上海美食推荐',
    '成都三日游攻略',
    '帮我查询北京天气',
    '请把这份行程保存下来'
])

const formatTime = (iso) => {
    if (!iso) return ''
    const d = new Date(iso)
    return `${d.getMonth() + 1}/${d.getDate()} ${d.getHours().toString().padStart(2, '0')}:${d.getMinutes().toString().padStart(2, '0')}`
}

const handleClickTag = (q) => { inputMessage.value = q; sendMessage() }

const onBack = () => router.back()

const newSession = () => {
    sessionId.value = 's-' + Date.now()
    localStorage.setItem('sessionId', sessionId.value)
    messages.value = []
    showToast('已开启新会话')
}

const loadMessages = async (sid) => {
    try {
        const list = (await get(`sessions/${encodeURIComponent(sid)}/messages`)) || []
        messages.value = list.map((m) => ({
            id: m.id,
            role: m.role === 'user' ? 'user' : 'ai',
            content: m.content || '',
            timestamp: m.createdAt
        }))
        scrollToBottom()
    } catch (e) {
        messages.value = []
    }
}

const switchSession = async (sid) => {
    if (isStreaming.value) {
        showToast('AI 回复中，请稍后再切换')
        return
    }
    sessionId.value = sid
    localStorage.setItem('sessionId', sid)
    showHistory.value = false
    await loadMessages(sid)
    showToast('已切换会话')
}

const loadSessions = async () => {
    try { sessions.value = (await get('sessions')) || [] } catch (e) {}
}

const sendMessage = () => {
    const msg = inputMessage.value.trim()
    if (!msg || isStreaming.value) return
    addUserMessage(msg)
    inputMessage.value = ''
    fetchAIResponse(msg)
}

const addUserMessage = (content) => {
    messages.value.push({
        id: Date.now(),
        role: 'user',
        content,
        timestamp: new Date().toISOString()
    })
    scrollToBottom()
}

const fetchAIResponse = (userMsg) => {
    isStreaming.value = true
    const aiMsgId = Date.now() + 1
    messages.value.push({
        id: aiMsgId,
        role: 'ai',
        content: '',
        timestamp: new Date().toISOString()
    })

    let fullResponse = ''
    fetchStream('chat', { message: userMsg, sessionId: sessionId.value },
        (chunk) => {
            // 仅渲染模型最终回答；工具调用细节由后端记录，不再展示在前端
            fullResponse += chunk
            const last = messages.value[messages.value.length - 1]
            if (last && last.role === 'ai') last.content = fullResponse
            scrollToBottom()
        },
        () => { isStreaming.value = false; scrollToBottom(); loadSessions() },
        (errMsg) => {
            const last = messages.value[messages.value.length - 1]
            if (last && last.role === 'ai') last.content = `抱歉，AI 发生错误：${errMsg}`
            isStreaming.value = false
            showToast('AI 回复失败')
            scrollToBottom()
        })
}

onMounted(() => {
    loadSessions()
    // 先取该会话历史消息（从未发过消息的客户端 sessionId 会返回空列表）
    loadMessages(sessionId.value)
    if (route.query.scene === 'detail' && route.query.city) {
        inputMessage.value = `我想了解一下${route.query.city}的旅游景点`
    }
})
</script>

<style scoped>
.page-header { height: 46px; }
.chat-page { display: flex; flex-direction: column; height: 100vh; padding-bottom: 0 !important; }
.chat-container { height: 580px; overflow-y: auto; padding: 16px; padding-bottom: 110px; }

.chat-empty { display: flex; flex-direction: column; align-items: center; justify-content: center; height: 100%; }
.quick-questions { margin-top: 32px; text-align: center; }
.quick-title { font-size: 14px; color: #999; margin-bottom: 16px; }
.quick-tag { margin: 8px; cursor: pointer; }

.message-list { display: flex; flex-direction: column; gap: 16px; }
.streaming-indicator { display: flex; align-items: center; gap: 8px; padding: 8px 16px; color: #999; font-size: 14px; }

.chat-input-area {
    position: fixed; bottom: 50px; left: 0; right: 0;
    background: #fff; padding: 8px 16px;
    box-shadow: 0 -2px 8px rgba(0, 0, 0, 0.05);
    max-width: 750px; margin: 0 auto;
}
.chat-input-area :deep(.van-field) { background: #f7f8fa; border-radius: 20px; padding: 8px 16px; }
.session-bar { display: flex; align-items: center; justify-content: space-between; padding-top: 4px; font-size: 12px; color: #999; }

.history-panel { padding: 16px; max-height: 60vh; overflow-y: auto; }
.section-title { font-size: 16px; font-weight: 600; margin-bottom: 12px; }
</style>