<script setup lang="ts">
import { computed, onUnmounted, reactive, ref } from 'vue'
import { useRoute, useRouter } from 'vue-router'
import { ElMessage, ElNotification } from 'element-plus'
import type { FormInstance, FormRules } from 'element-plus'
import { login, register, sendSmsCode, smsLogin } from '@/api/auth'
import type { AuthResult } from '@/api/types'
import { useUserStore } from '@/stores/user'
import printerImg from '@/assets/banners/printer.webp'

const route = useRoute()
const router = useRouter()
const userStore = useUserStore()

const mode = ref<'login' | 'sms' | 'register'>('login')
const formRef = ref<FormInstance>()
const submitting = ref(false)
/** 演示账号提示：仅 DEV 构建或显式 VITE_SHOW_DEMO_HINT=true 时显示（交付构建默认不出现） */
const demoHint =
  import.meta.env.DEV || import.meta.env.VITE_SHOW_DEMO_HINT === 'true'
    ? '演示账号：testuser / 123456'
    : ''

const form = reactive({
  username: '',
  password: '',
  confirmPassword: '',
  nickname: '',
  phone: '',
  code: '',
  agreed: false,
})

// 与后端 DTO 保持一致：注册要求至少 8 位且同时含字母和数字；
// 登录只做基本长度校验，兼容历史账号（如演示账号 123456）。
const STRONG_PASSWORD = /^(?=.*[A-Za-z])(?=.*\d).{8,64}$/
// 手机号与验证码规则和后端 DTO 保持一致
const PHONE_RE = /^1[3-9]\d{9}$/
const SMS_CODE_RE = /^\d{6}$/

/** 验证码发送后的倒计时（秒）与发送中状态 */
const countdown = ref(0)
const sendingCode = ref(false)
let countdownTimer: number | undefined

const rules: FormRules = {
  username: [
    { required: true, message: '请输入用户名', trigger: 'blur' },
    { min: 3, max: 32, message: '用户名长度需在 3-32 个字符之间', trigger: 'blur' },
  ],
  password: [
    { required: true, message: '请输入密码', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        if (!value) {
          callback()
          return
        }
        if (mode.value === 'register' && !STRONG_PASSWORD.test(value)) {
          callback(new Error('密码至少 8 位，且需同时包含字母和数字'))
          return
        }
        if (mode.value === 'login' && (value.length < 6 || value.length > 64)) {
          callback(new Error('密码长度需在 6-64 个字符之间'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
  phone: [
    { required: true, message: '请输入手机号', trigger: 'blur' },
    { pattern: PHONE_RE, message: '手机号格式错误', trigger: 'blur' },
  ],
  code: [
    { required: true, message: '请输入验证码', trigger: 'blur' },
    { pattern: SMS_CODE_RE, message: '验证码为 6 位数字', trigger: 'blur' },
  ],
  nickname: [{ max: 32, message: '昵称最长 32 个字符', trigger: 'blur' }],
  confirmPassword: [
    { required: true, message: '请再次输入密码', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        // 登录态没有这个字段（v-if），这里只守注册态
        if (mode.value !== 'register' || !value) {
          callback()
          return
        }
        if (value !== form.password) {
          callback(new Error('两次输入的密码不一致'))
          return
        }
        callback()
      },
      trigger: 'blur',
    },
  ],
}

/**
 * 按钮门禁：用户名 / 密码为空不能提交；注册还要求确认密码非空并勾选协议。
 * 校验规则仍负责提示具体错误（长度、强度、两次不一致），这里只是让按钮先不可点。
 */
const canSubmit = computed(() => {
  if (mode.value === 'sms') {
    return PHONE_RE.test(form.phone) && SMS_CODE_RE.test(form.code)
  }
  if (!form.username.trim() || !form.password) return false
  if (mode.value === 'register') {
    return form.confirmPassword !== '' && form.agreed
  }
  return true
})

/** 「获取验证码」按钮是否可点 */
const canSendCode = computed(
  () => PHONE_RE.test(form.phone) && countdown.value === 0 && !sendingCode.value,
)

const headTitle = computed(() => {
  if (mode.value === 'register') return '创建账号'
  if (mode.value === 'sms') return '验证码登录'
  return '欢迎回来'
})

const headText = computed(() => {
  if (mode.value === 'register') return '注册后即可下单、领券，并管理售后。'
  if (mode.value === 'sms') return '手机号收验证码，未注册会自动创建顾客账号。'
  return '登录后继续你的购物车和订单。'
})

function switchMode(next: 'login' | 'sms' | 'register') {
  mode.value = next
  formRef.value?.clearValidate()
}

/** 获取验证码：成功后开始 60 秒倒计时，并在顶部通知里直接显示验证码（演示模式）。 */
async function handleSendCode() {
  if (!PHONE_RE.test(form.phone)) {
    ElMessage.warning('请输入正确的手机号')
    return
  }
  if (sendingCode.value || countdown.value > 0) return

  sendingCode.value = true
  try {
    const result = await sendSmsCode(form.phone)
    startCountdown()
    const minutes = Math.round(result.expiresInSeconds / 60)
    ElNotification({
      title: '验证码已发送',
      message: `验证码：${result.code}，${minutes} 分钟内有效`,
      type: 'success',
      duration: 10_000,
    })
  } catch {
    // 冷却中 / 被限流，拦截器已经提示过
  } finally {
    sendingCode.value = false
  }
}

function startCountdown() {
  countdown.value = 60
  if (countdownTimer !== undefined) window.clearInterval(countdownTimer)
  countdownTimer = window.setInterval(() => {
    countdown.value -= 1
    if (countdown.value <= 0) {
      window.clearInterval(countdownTimer)
      countdownTimer = undefined
    }
  }, 1000)
}

onUnmounted(() => {
  if (countdownTimer !== undefined) window.clearInterval(countdownTimer)
})

async function submit() {
  // 按钮已按 canSubmit 置灰；回车提交仍可能走到这里，先给出明确提示
  if (mode.value === 'register' && !form.agreed) {
    ElMessage.warning('请先阅读并同意《用户协议》与《隐私政策》')
    return
  }

  const valid = await formRef.value?.validate().catch(() => false)
  if (!valid) return

  submitting.value = true
  try {
    let result: AuthResult
    if (mode.value === 'login') {
      result = await login(form.username, form.password)
    } else if (mode.value === 'sms') {
      result = await smsLogin(form.phone, form.code)
    } else {
      result = await register(form.username, form.password, form.nickname || undefined)
    }

    userStore.save(result)
    ElMessage.success(mode.value === 'register' ? '注册成功' : '登录成功')

    // 打回原处：从「加购」跳过来的，登录完直接回到那件商品
    const redirect = route.query.redirect
    router.push(typeof redirect === 'string' ? redirect : '/')
  } catch {
    // 用户名已存在 / 密码错误 / 被限流，拦截器已经提示过
  } finally {
    submitting.value = false
  }
}
</script>

<template>
  <div class="auth-shell">
    <div class="auth-card">
      <!-- 左：品牌画报。产品图贴底出血，文字压在图片同色的粉底上 -->
      <aside class="brand-panel">
        <RouterLink to="/" class="wordmark">一次买够</RouterLink>

        <div class="brand-copy">
          <h1 class="brand-title">电子设备，<br />一次买够。</h1>
          <p class="brand-text">
            打印机、路由器、笔记本——跨店装进同一个购物车，按店铺拆单，一次结算。
          </p>
        </div>

        <img
          class="brand-img"
          :src="printerImg"
          width="2000"
          height="750"
          alt="粉色影棚中的打印机、A4 纸与硒鼓"
        />
      </aside>

      <!-- 右：登录 / 注册表单 -->
      <section class="form-panel">
        <header class="form-head">
          <h2>{{ headTitle }}</h2>
          <p>{{ headText }}</p>
        </header>

        <div v-if="mode !== 'register'" class="auth-tabs" role="tablist" aria-label="登录方式">
          <button
            type="button"
            role="tab"
            class="auth-tab"
            :class="{ 'is-active': mode === 'login' }"
            :aria-selected="mode === 'login'"
            @click="switchMode('login')"
          >
            密码登录
          </button>
          <button
            type="button"
            role="tab"
            class="auth-tab"
            :class="{ 'is-active': mode === 'sms' }"
            :aria-selected="mode === 'sms'"
            @click="switchMode('sms')"
          >
            验证码登录
          </button>
        </div>

        <el-form
          ref="formRef"
          :model="form"
          :rules="rules"
          label-position="top"
          @submit.prevent
        >
          <el-form-item v-if="mode !== 'sms'" label="用户名" prop="username">
            <el-input
              v-model="form.username"
              autocomplete="username"
              placeholder="3-32 个字符"
            />
          </el-form-item>

          <el-form-item v-if="mode !== 'sms'" label="密码" prop="password">
            <el-input
              v-model="form.password"
              type="password"
              :autocomplete="mode === 'register' ? 'new-password' : 'current-password'"
              :placeholder="mode === 'register' ? '至少 8 位，含字母和数字' : '请输入密码'"
              show-password
              @keyup.enter="submit"
            />
          </el-form-item>

          <template v-if="mode === 'sms'">
            <el-form-item label="手机号" prop="phone">
              <el-input
                v-model="form.phone"
                type="tel"
                maxlength="11"
                autocomplete="tel"
                placeholder="11 位手机号"
              />
            </el-form-item>

            <el-form-item label="验证码" prop="code">
              <div class="code-row">
                <el-input
                  v-model="form.code"
                  maxlength="6"
                  inputmode="numeric"
                  autocomplete="one-time-code"
                  placeholder="6 位数字"
                  @keyup.enter="submit"
                />
                <button
                  type="button"
                  class="code-btn"
                  :disabled="!canSendCode"
                  @click="handleSendCode"
                >
                  {{ countdown > 0 ? `${countdown}s 后重发` : sendingCode ? '发送中…' : '获取验证码' }}
                </button>
              </div>
            </el-form-item>
          </template>

          <el-form-item v-if="mode === 'register'" label="确认密码" prop="confirmPassword">
            <el-input
              v-model="form.confirmPassword"
              type="password"
              autocomplete="new-password"
              placeholder="再次输入密码"
              show-password
              @keyup.enter="submit"
            />
          </el-form-item>

          <el-form-item v-if="mode === 'register'" label="昵称（选填）" prop="nickname">
            <el-input
              v-model="form.nickname"
              autocomplete="nickname"
              placeholder="不填就用用户名"
              @keyup.enter="submit"
            />
          </el-form-item>

          <el-form-item v-if="mode === 'register'" class="agree-item">
            <el-checkbox v-model="form.agreed">
              已阅读并同意
              <!-- 点链接不勾选复选框（打开新标签页看协议） -->
              <RouterLink to="/terms" target="_blank" rel="noopener" @click.stop>
                《用户协议》
              </RouterLink>
              与
              <RouterLink to="/privacy" target="_blank" rel="noopener" @click.stop>
                《隐私政策》
              </RouterLink>
            </el-checkbox>
          </el-form-item>

          <button
            type="button"
            class="submit-btn"
            :disabled="submitting || !canSubmit"
            @click="submit"
          >
            {{ submitting ? '请稍候…' : mode === 'register' ? '注册并登录' : '登录' }}
          </button>
        </el-form>

        <p class="switch">
          <template v-if="mode === 'register'">
            已有账号？
            <button type="button" class="link-btn" @click="switchMode('login')">直接登录</button>
          </template>
          <template v-else>
            还没有账号？
            <button type="button" class="link-btn" @click="switchMode('register')">注册一个</button>
          </template>
        </p>

        <!-- 仅开发/显式演示构建展示；正式交付构建不带演示入口 -->
        <p v-if="demoHint" class="hint">{{ demoHint }}</p>
      </section>
    </div>

    <p class="page-note">
      <RouterLink to="/terms">用户协议</RouterLink>
      <span class="dot" aria-hidden="true">·</span>
      <RouterLink to="/privacy">隐私政策</RouterLink>
      <span class="dot" aria-hidden="true">·</span>
      <span>学习 / 演示项目，支付与物流均为模拟，不构成真实交易</span>
    </p>
  </div>
</template>

<style scoped>
.auth-shell {
  min-height: 100vh;
  display: flex;
  flex-direction: column;
  align-items: center;
  /* safe：内容高于视口时退回顶部对齐，而不是把卡片顶部裁掉 */
  justify-content: safe center;
  gap: 20px;
  padding: 32px 24px;
}

.auth-card {
  display: grid;
  grid-template-columns: 1.06fr 0.94fr;
  width: min(1120px, 100%);
  min-height: 660px;
  overflow: hidden;
  background: #fff;
  border-radius: 28px;
  /* 阴影带粉但压得很低：大卡片用大偏移 + 大模糊，不要一圈发光 */
  box-shadow:
    0 30px 70px rgba(178, 59, 99, 0.13),
    0 4px 14px rgba(178, 59, 99, 0.06);
  animation: card-in 0.6s cubic-bezier(0.16, 1, 0.3, 1) both;
}

@keyframes card-in {
  from {
    opacity: 0;
    transform: translateY(14px);
  }
  to {
    opacity: 1;
    transform: none;
  }
}

/* ── 左栏：画报 ── */

.brand-panel {
  display: flex;
  flex-direction: column;
  padding: 48px 56px 0;
  /* 贴着图片自身的明暗走：左端 #f9d5dd，右端偏亮的影棚背景。
     图贴底后整栏像同一块影棚背景，而不是「粉块 + 图」两段 */
  background: linear-gradient(100deg, #f9d5dd 0%, #fbe4e9 62%, #fdf0f1 100%);
}

.wordmark {
  align-self: flex-start;
  font-size: 20px;
  font-weight: 800;
  letter-spacing: -0.02em;
  color: var(--c-pink);
  text-decoration: none;
  border-radius: 4px;
}

.wordmark:focus-visible {
  outline: 2px solid var(--c-pink);
  outline-offset: 3px;
}

.brand-copy {
  /* 把标题推到下半部分，顶部留给 wordmark 和大片留白 */
  margin-top: auto;
  padding-bottom: 40px;
}

.brand-title {
  margin: 0;
  font-size: clamp(32px, 3.3vw, 44px);
  font-weight: 800;
  line-height: 1.18;
  letter-spacing: -0.035em;
  color: var(--c-text);
  text-wrap: balance;
}

.brand-text {
  max-width: 30em;
  margin: 18px 0 0;
  font-size: 15px;
  line-height: 1.8;
  color: #5a4650;
}

.brand-img {
  display: block;
  /* 抵消左栏左右内边距，图片出血到卡片边缘；底部由 overflow 裁齐 */
  width: calc(100% + 112px);
  height: auto;
  margin: 0 -56px;
  /* 图片顶部渐隐进左栏底色，避免「粉底 + 图」之间出现一条硬接缝 */
  mask-image: linear-gradient(to bottom, transparent 0, #000 48px);
  -webkit-mask-image: linear-gradient(to bottom, transparent 0, #000 48px);
}

/* ── 右栏：表单 ── */

.form-panel {
  display: flex;
  flex-direction: column;
  justify-content: center;
  padding: 56px 64px;
  background: #fff;
}

.form-head h2 {
  margin: 0;
  font-size: 28px;
  font-weight: 700;
  letter-spacing: -0.03em;
  color: var(--c-text);
}

.form-head p {
  margin: 10px 0 30px;
  font-size: 14px;
  line-height: 1.7;
  color: var(--c-text-3);
}

/* ── 登录方式切换 ── */

.auth-tabs {
  display: flex;
  gap: 6px;
  padding: 4px;
  margin-bottom: 22px;
  background: #faf4f6;
  border-radius: 12px;
}

.auth-tab {
  flex: 1;
  height: 36px;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  color: var(--c-text-3);
  background: transparent;
  border: 0;
  border-radius: 9px;
  cursor: pointer;
  transition: background 0.16s, color 0.16s;
}

.auth-tab.is-active {
  color: var(--c-pink);
  background: #fff;
  box-shadow: 0 2px 8px rgba(178, 59, 99, 0.12);
}

.auth-tab:focus-visible {
  outline: 2px solid var(--c-pink);
  outline-offset: 2px;
}

/* ── 验证码行：输入框 + 获取验证码按钮 ── */

.code-row {
  display: flex;
  gap: 10px;
  width: 100%;
}

.code-row :deep(.el-input) {
  flex: 1;
}

.code-btn {
  flex: none;
  min-width: 112px;
  height: 46px;
  padding: 0 12px;
  font: inherit;
  font-size: 13px;
  font-weight: 600;
  color: var(--c-pink);
  background: #fff;
  border: 1px solid #ecdbe2;
  border-radius: 12px;
  cursor: pointer;
  transition: border-color 0.16s, background 0.16s;
}

.code-btn:hover:not(:disabled) {
  border-color: var(--c-pink);
}

.code-btn:disabled {
  color: var(--c-text-3);
  background: #faf4f6;
  border-color: #efe4e8;
  cursor: not-allowed;
}

.code-btn:focus-visible {
  outline: 2px solid var(--c-pink);
  outline-offset: 2px;
}

.form-panel :deep(.el-form-item) {
  margin-bottom: 18px;
}

.form-panel :deep(.el-form-item__label) {
  padding-bottom: 6px;
  font-size: 13px;
  font-weight: 500;
  line-height: 1.4;
  color: var(--c-text-2);
}

/* 输入框统一收成细边框；Element 用 box-shadow 画边框，这里接管三种状态 */
.form-panel :deep(.el-input__wrapper) {
  min-height: 46px;
  padding: 0 14px;
  border-radius: 12px;
  background: #fff;
  box-shadow: 0 0 0 1px #ecdbe2 inset;
  transition: box-shadow 0.18s ease;
}

.form-panel :deep(.el-input__wrapper:hover) {
  box-shadow: 0 0 0 1px #dcc5cf inset;
}

.form-panel :deep(.el-input__wrapper.is-focus) {
  box-shadow:
    0 0 0 1.5px var(--c-pink) inset,
    0 0 0 4px rgba(178, 59, 99, 0.09);
}

.form-panel :deep(.el-form-item.is-error .el-input__wrapper) {
  box-shadow: 0 0 0 1.5px var(--el-color-danger) inset;
}

.form-panel :deep(.el-input__inner) {
  font-size: 14px;
}

.submit-btn {
  width: 100%;
  height: 48px;
  margin-top: 6px;
  font: inherit;
  font-size: 15px;
  font-weight: 600;
  letter-spacing: 0.02em;
  color: #fff;
  background: var(--c-pink);
  border: 0;
  border-radius: var(--radius-btn);
  cursor: pointer;
  transition: background 0.16s, transform 0.1s;
}

.submit-btn:hover:not(:disabled) {
  background: var(--c-pink-hover);
}

.submit-btn:active:not(:disabled) {
  transform: translateY(1px);
}

.submit-btn:disabled {
  background: var(--c-pink-soft);
  color: var(--c-pink);
  /* 表单未填完 / 未勾协议时也是禁用态，用 not-allowed 而不是进度光标 */
  cursor: not-allowed;
}

.submit-btn:focus-visible {
  outline: 2px solid var(--c-pink);
  outline-offset: 3px;
}

.switch {
  margin: 18px 0 0;
  font-size: 13px;
  color: var(--c-text-3);
}

.link-btn {
  padding: 0;
  font: inherit;
  color: var(--c-pink);
  background: none;
  border: 0;
  cursor: pointer;
  text-underline-offset: 3px;
}

.link-btn:hover {
  text-decoration: underline;
}

.link-btn:focus-visible {
  outline: 2px solid var(--c-pink);
  outline-offset: 3px;
  border-radius: 4px;
}

/* 协议勾选：字号与表单小字一致，长文案允许换行 */
.agree-item {
  margin-bottom: 14px;
}

.agree-item :deep(.el-checkbox) {
  height: auto;
  align-items: flex-start;
  white-space: normal;
}

.agree-item :deep(.el-checkbox__input) {
  margin-top: 3px;
}

.agree-item :deep(.el-checkbox__label) {
  font-size: 12px;
  line-height: 1.7;
  color: var(--c-text-3);
  white-space: normal;
}

.agree-item :deep(a) {
  color: var(--c-pink);
  text-decoration: none;
}

.agree-item :deep(a:hover) {
  text-decoration: underline;
}

.hint {
  margin: 22px 0 0;
  font-size: 12px;
  color: var(--c-text-3);
}

.page-note {
  margin: 0;
  font-size: 12px;
  color: var(--c-text-3);
  text-align: center;
}

.page-note a {
  color: var(--c-text-3);
  text-decoration: none;
}

.page-note a:hover {
  color: var(--c-pink);
  text-decoration: underline;
}

.page-note .dot {
  margin: 0 6px;
}

/* ── 窄屏：收起画报，保留一条品牌带，表单优先 ── */

@media (max-width: 920px) {
  .auth-shell {
    justify-content: flex-start;
    padding: 20px 16px;
  }

  .auth-card {
    grid-template-columns: 1fr;
    min-height: 0;
    border-radius: 22px;
  }

  .brand-panel {
    padding: 24px 24px 22px;
    background: linear-gradient(100deg, #f9d5dd 0%, #fbe4e9 62%, #fdf0f1 100%);
  }

  .brand-copy {
    margin-top: 14px;
    padding-bottom: 0;
  }

  .brand-title {
    font-size: 26px;
    line-height: 1.22;
  }

  .brand-text,
  .brand-img {
    display: none;
  }

  .form-panel {
    padding: 28px 24px 32px;
  }

  .form-head h2 {
    font-size: 24px;
  }

  .form-head p {
    margin-bottom: 24px;
  }
}
</style>
