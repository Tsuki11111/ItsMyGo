#!/usr/bin/env node
/**
 * 单个服务的启动包装器（dev:joint 用）。
 *
 * dev-joint 用 `start` 给每个服务开一个独立控制台，再由本脚本拉起真正的服务：
 * 服务的 stdout / stderr 走管道到这里，这里同时写两份：
 *   1. 控制台窗口（process.stdout，Node 在 TTY 下按 UTF-8 输出）；
 *   2. 仓库 .dev-logs/<name>.log（追加）。
 *
 * 这样窗口能实时看日志，文件也完整落盘；即使窗口被关掉，日志仍然继续写文件。
 *
 * 配置文件由 dev-joint 生成：{ logFile, title, cwd, command, args, env, unsetEnv }。
 * env 只放少量非敏感覆盖（JAVA_HOME / ITS_MYGO_BASE_URL），密钥仍从进程环境继承。
 */
import { spawn } from 'node:child_process'
import { appendFileSync, createWriteStream, readFileSync } from 'node:fs'

const configPath = process.argv[2]
if (!configPath) {
  console.error('用法：node scripts/service-runner.mjs <config.json>')
  process.exit(1)
}

const config = JSON.parse(readFileSync(configPath, 'utf8'))
const logFile = config.logFile

appendFileSync(logFile, `\n===== ${new Date().toISOString()} 启动 =====\n`)
const logStream = createWriteStream(logFile, { flags: 'a' })

// 控制台窗口标题：npm 的子 shell 启动时会把标题改成 cmd.exe 的路径，
// 所以服务起来后再补设几次，让用户能按标题认出是哪个服务。
// （process.title 在 Windows 上就是 SetConsoleTitle；非 Windows 上无窗口，仅改进程名。）
function applyWindowTitle() {
  if (config.title) process.title = config.title
}
applyWindowTitle()
for (const delay of [2000, 5000, 10000]) {
  setTimeout(applyWindowTitle, delay)
}

// 只覆盖少量配置：完整环境从 dev-joint 继承，密钥不落盘
const env = { ...process.env, ...(config.env ?? {}) }
for (const key of config.unsetEnv ?? []) {
  delete env[key]
}

const child = spawn(config.command, config.args ?? [], {
  cwd: config.cwd,
  env,
  stdio: ['ignore', 'pipe', 'pipe'],
})

let finished = false

/** 同一份输出同时进控制台和日志文件。 */
function forward(chunk) {
  logStream.write(chunk)
  try {
    process.stdout.write(chunk)
  } catch {
    // 控制台窗口已关闭 / 不可写：忽略，日志文件仍然完整
  }
}

// 控制台被关掉时写 stdout 会触发 EPIPE；不让它把 runner 带崩
process.stdout.on('error', () => {})

child.stdout.on('data', forward)
child.stderr.on('data', forward)

child.on('error', (error) => {
  forward(Buffer.from(`[service-runner] 启动失败：${error.message}\n`))
  finish(1)
})

child.on('exit', (code, signal) => {
  forward(Buffer.from(`[service-runner] 服务退出 code=${code} signal=${signal}\n`))
  finish(code ?? 0)
})

function finish(code) {
  if (finished) return
  finished = true
  logStream.end()
  // 留一点时间让最后一段日志落盘
  setTimeout(() => process.exit(code), 100)
}

// Ctrl+C / 关闭窗口时把服务一起带走（taskkill /T 之外的兜底）
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => {
    if (!child.killed) child.kill(signal)
  })
}
