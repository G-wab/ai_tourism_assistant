<template>
    <div class="page-container">
        <div class="page-header">
            <van-nav-bar title="智能旅游助手" />
        </div>
        <div class="page-content">
            <van-notice-bar
                left-icon="info-o"
                text="基于 AI 的智能景点介绍与行程规划系统"
                style="margin-bottom: 16px"
            />
             <div class="card search-card">
                <div class="section-title">
                    规划你的旅程
                </div>
                 <van-field
                    @click="showCityPicker = true"
                    is-link
                    readonly
                    v-model="formData.city"
                    label="目的地"
                    placeholder="请选择城市"
                    style="background: #f7f8fa; border-radius: 8px;margin-bottom: 12px;"
                 />
                 <van-field
                    v-model="formData.budget"
                    type="number"
                    label="预算（元）"
                    placeholder="请输入预算金额"
                    :border="false"
                    style="background: #f7f8fa; border-radius: 8px;margin-bottom: 12px;"
                 />
                 <van-field
                    v-model="formData.days"
                    type="digit"
                    label="天数"
                    placeholder="请输入天数"
                    :border="false"
                    style="background: #f7f8fa; border-radius: 8px;margin-bottom: 12px;"
                 />
                 <van-button
                    type="primary"
                    size="large"
                    round
                    :loading="isLoading"
                    @click="handleSubmit"
                >
                    开始规划
                </van-button>
            </div>
            <div class="card quick-actions">
                <div class="section-title">
                    快捷入口
                </div>
                <van-grid :column-num="2" :gutter="12">
                    <van-grid-item @click="goPage('/chat')" icon="chat-o" text="AI 对话" />
                    <van-grid-item @click="goPage('/profile')" icon="user-o" text="我的" />
                </van-grid>
            </div>
            <div class="card popular-destinations">
                <div class="section-title">
                    热门目的地
                </div>
                <van-grid :column-num="4" :gutter="8">
                    <van-grid-item @click="selectedCity(city)" v-for="(city, index) in popularCities" :key="index">
                        <div class="city-tag" :class="{ active: formData.city === city }">
                            {{ city }}
                        </div>
                    </van-grid-item>
                </van-grid>
            </div>
        </div>
        <van-popup
            round
            v-model:show="showCityPicker"
            position="bottom"
        >
            <div class="city-picker-panel">
                <div class="city-picker-header">
                    <span class="city-picker-action" @click="showCityPicker = false">取消</span>
                    <span class="city-picker-title">选择目的地</span>
                    <span class="city-picker-action" @click="showCityPicker = false">关闭</span>
                </div>
                <div class="city-list">
                    <div
                        v-for="city in allCities"
                        :key="city"
                        class="city-option"
                        :class="{ active: formData.city === city }"
                        @click="chooseCity(city)"
                    >
                        {{ city }}
                    </div>
                </div>
            </div>
        </van-popup>
    </div>
</template>
<script setup>
import { ref, reactive } from 'vue'
import { useRouter } from 'vue-router'
import { showToast } from 'vant'

// 路由实例
const router = useRouter()

// 旅游规划表单数据
const formData = reactive({
    city: '',
    budget: null,
    days: null
})
// 城市选择器显示状态
const showCityPicker = ref(false)

const allCities = [
  '北京', '上海', '广州', '深圳', '成都', '杭州', '西安', '重庆',
  '南京', '武汉', '苏州', '长沙', '天津', '郑州', '济南', '青岛',
  '大连', '沈阳', '哈尔滨', '长春', '福州', '厦门', '南昌', '合肥',
  '昆明', '贵阳', '南宁', '桂林', '海口', '三亚', '丽江', '大理',
  '兰州', '乌鲁木齐', '拉萨', '呼和浩特', '太原', '石家庄'
]

const popularCities = ['北京', '上海', '广州', '深圳', '成都', '杭州', '西安', '重庆']

const chooseCity = (city) => {
  formData.city = city
  showCityPicker.value = false
}

// 加载状态
const isLoading = ref(false)

// 提交表单
const handleSubmit = async () => {
  // 校验放在置 loading 之前，避免校验不通过时按钮一直转圈
  // 判断目的地
  if (!formData.city) {
    showToast('请选择目的地')
    return
  }
  // 判断预算
  if (!formData.budget || formData.budget < 100) {
    showToast('预算不能低于100元')
    return
  }
  // 判断天数
  if (!formData.days || formData.days < 1 || formData.days > 30) {
    showToast('天数必须在1-30天之间')
    return
  }
  isLoading.value = true
  try {
    router.push({
          path: '/detail',
          query: {
              city: formData.city,
              budget: formData.budget,
              days: formData.days
          }
      })
  } finally {
    isLoading.value = false
  }
}



// 跳转页面
const goPage = (path) => {
  router.push(path)
}

// 选择热门目的地
const selectedCity = (city) => {
  formData.city = city
}



</script>
<style scoped>
    .search-card {
        margin-bottom: 16px
    }
    .city-tag {
        padding: 8px 12px;
        border-radius: 16px;
        font-size: 14px;
        color: #666;
        background: #f7f8fa;
        transition: all 0.3s;
    }
    .city-tag.active {
        background: #1989fa;
        color: #fff;
    }

.city-picker-panel {
    display: flex;
    flex-direction: column;
    max-height: 70vh;
}
.city-picker-header {
    display: flex;
    align-items: center;
    justify-content: space-between;
    padding: 14px 16px;
    border-bottom: 1px solid #f2f3f5;
    flex-shrink: 0;
}
.city-picker-title {
    font-size: 16px;
    font-weight: 600;
    color: #323233;
}
.city-picker-action {
    font-size: 14px;
    color: #1989fa;
    cursor: pointer;
    min-width: 32px;
}
.city-list {
    display: grid;
    grid-template-columns: repeat(4, 1fr);
    gap: 8px;
    padding: 12px 16px 20px;
    overflow-y: auto;
    -webkit-overflow-scrolling: touch;
    max-height: 56vh;
}
.city-option {
    padding: 10px 4px;
    text-align: center;
    font-size: 14px;
    color: #323233;
    background: #f7f8fa;
    border-radius: 8px;
    cursor: pointer;
    user-select: none;
}
.city-option.active {
    background: #1989fa;
    color: #fff;
}
</style>
