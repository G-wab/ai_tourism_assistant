import axios from 'axios'

// 后端服务地址：可通过前端环境变量 VITE_API_BASE_URL 覆盖，未设置时使用本地默认地址
const BASE_URL = import.meta.env.VITE_API_BASE_URL || 'http://localhost:3200/api/travel'

const TOKEN_KEY = 'token'
const USER_KEY = 'user'

export const getToken = () => localStorage.getItem(TOKEN_KEY) || ''

export const clearAuth = () => {
    localStorage.removeItem(TOKEN_KEY)
    localStorage.removeItem(USER_KEY)
    localStorage.removeItem('sessionId')
}

const redirectToLoginIfNeeded = () => {
    if (window.location.pathname !== '/login') {
        window.location.href = '/login'
    }
}

// 创建axios的实例
const request = axios.create({
    baseURL: BASE_URL,
    // 需略大于后端大模型超时（llm.timeout-seconds=300），否则前端会比后端提前中断，拿不到错误信息
    timeout: 320000,
    headers: {
        'Content-Type': 'application/json'
    }
})


// 封装拦截器
request.interceptors.request.use(
    config => {
        const token = getToken()
        if (token) {
            config.headers.Authorization = `Bearer ${token}`
        }
        return config
    },
    error => {
        return Promise.reject(error)
    }
)

// 封装响应拦截器
request.interceptors.response.use(
    response => {
        return response.data.data
    },
    error => {
        if (error && error.response && error.response.status === 401) {
            clearAuth()
            redirectToLoginIfNeeded()
        }
        const data = error && error.response && error.response.data
        const message = (data && data.message) || (error && error.message) || '请求失败'
        return Promise.reject(new Error(message))
    }
)

export function post(url, data) {
    return request.post(url, data)
}

export function get(url, params) {
    return request.get(url, { params })
}

// 处理流式接口
export async function fetchStream(url, data, onChunk, onComplete, onError) {
    const controller = new AbortController()
    let finished = false

    const finishComplete = () => {
        if (finished) return true
        finished = true
        if (onComplete) onComplete()
        return true
    }

    const finishError = (message) => {
        if (finished) return true
        finished = true
        if (onError) onError(message)
        return true
    }

    const handleLine = (line) => {
        const trimmed = line.trim()
        // SSE 注释行或空行直接跳过
        if (!trimmed || trimmed.startsWith(':')) return false
        if (!trimmed.startsWith('data:')) return false
        const jsonStr = trimmed.substring(5).trim()
        if (!jsonStr) return false
        try {
            const jsonData = JSON.parse(jsonStr)
            if (jsonData.type === 'chunk') {
                if (onChunk && typeof jsonData.content === 'string') {
                    onChunk(jsonData.content)
                }
            } else if (jsonData.done === true || jsonData.type === 'done') {
                return finishComplete()
            } else if (jsonData.error) {
                return finishError(jsonData.error)
            }
        } catch (error) {
            // 单条异常数据不中断整条流，记录后继续消费后续事件
            console.warn('流式数据解析异常', error)
        }
        return false
    }

    try {
        const headers = { 'Content-Type': 'application/json' }
        const token = getToken()
        if (token) {
            headers.Authorization = `Bearer ${token}`
        }
        const response = await fetch(`${BASE_URL}/${url}`, {
            method: 'POST',
            headers,
            body: JSON.stringify(data),
            signal: controller.signal
        })

        if (response.status === 401) {
            clearAuth()
            redirectToLoginIfNeeded()
        }

        if (!response.ok) {
            let message = `请求失败：HTTP ${response.status}`
            try {
                const body = await response.json()
                if (body && body.message) message = body.message
            } catch (ignore) {
                // 非 JSON 错误响应沿用 HTTP 状态提示
            }
            throw new Error(message)
        }
        if (!response.body) {
            throw new Error('当前浏览器不支持流式响应读取')
        }

        const reader = response.body.getReader()
        const decoder = new TextDecoder()
        // 跨分块缓冲：一次读取可能只包含半行事件，必须等换行后再解析
        let buffer = ''

        while (true) {
            const { done, value } = await reader.read()
            if (done) break
            buffer += decoder.decode(value, { stream: true })

            let newlineIndex
            while ((newlineIndex = buffer.indexOf('\n')) >= 0) {
                const line = buffer.slice(0, newlineIndex)
                buffer = buffer.slice(newlineIndex + 1)
                if (handleLine(line)) return
            }
        }

        buffer += decoder.decode()
        if (buffer.trim() && handleLine(buffer)) return
        if (!finished) finishComplete()
    } catch (error) {
        if (!finished) finishError(error && error.message ? error.message : String(error))
    }
}
