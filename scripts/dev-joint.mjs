#!/usr/bin/env node
/**
 * 开发环境联合启动入口（跨平台）
 *
 * 一键拉起开发环境需要的全部进程：
 *   1. dev-infra 中间件（MySQL/Redis/MinIO/RabbitMQ/Mongo/Milvus/Neo4j…，已在跑则复用）
 *   2. ItsMyGo 后端（mvnw spring-boot:run，端口取项目根 .env 的 SERVER_PORT，默认 8080）
 *   3. ItsMyGo 前端（Vite，5173）
 *   4. rag_helper 三个本地进程（venv：8001 导入 / 8002 chat / 8003 gRPC）
 *   5. 每个服务在独立控制台窗口实时显示日志，同时写入 .dev-logs/*.log
 *
 * 用法：
 *   npm run dev:joint           启动（已启动会拒绝，避免端口冲突）
 *   npm run dev:joint:stop      停止应用进程，并 down 掉 dev-infra 容器（数据卷保留）
 *   npm run dev:joint:status    查看进程与健康状态
 *
 * rag_helper 目录：RAG_HELPER_DIR 环境变量 / 仓库根 .rag-helper-dir 文件 / 默认 ../rag_helper。
 * 依赖：Docker、Node、rag_helper 的 .venv；JDK 17+（优先读项目根 .env 的 JAVA_HOME，
 * 缺省时按 JAVA_HOME / PATH 自动探测，版本不符直接报错）。
 * 日志与 PID：仓库根 .dev-logs/（已 gitignore）。
 */
import { spawn, spawnSync } from 'node:child_process'
import { randomBytes } from 'node:crypto'
import { existsSync, mkdirSync, readFileSync, rmSync, writeFileSync } from 'node:fs'
import net from 'node:net'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

import { MIN_JAVA_MAJOR, resolveJavaHome } from './lib/java-home.mjs'

const ROOT = join(dirname(fileURLToPath(import.meta.url)), '..')
const LOG_DIR = join(ROOT, '.dev-logs')
const PID_FILE = join(LOG_DIR, 'processes.json')
const IS_WIN = process.platform === 'win32'

// 后端端口跟项目根 .env 的 SERVER_PORT（application.yml 缺省 8080）。
// 8080 被本机 Tomcat 等程序占用时只改 .env，健康检查不会还傻等 8080。
const BACKEND_PORT = Number(readEnvFile(join(ROOT, '.env'), 'SERVER_PORT')) || 8080
// 本地所有 HTTP 访问统一走 dev-infra 的 nginx（缺省 9090）：浏览器、Vite 代理、
// rag_helper 回调都只认这个入口，后端换端口只改 dev-infra/.env 的 JAVA_PORT。
const PROXY_PORT = Number(readEnvFile(join(ROOT, '.env'), 'DEV_PROXY_PORT')) || 9090

const SERVICES = {
  backend: { label: 'ItsMyGo 后端', port: BACKEND_PORT, health: `http://127.0.0.1:${BACKEND_PORT}/api/health` },
  frontend: { label: 'ItsMyGo 前端', port: 5173, health: 'http://127.0.0.1:5173/' },
  'rag-import': { label: 'rag_helper 导入', port: 8001, health: null },
  'rag-chat': { label: 'rag_helper chat', port: 8002, health: 'http://127.0.0.1:8002/health' },
  'rag-grpc': { label: 'rag_helper gRPC', port: 8003, health: null },
}

function fail(message) {
  console.error(`\n[dev:joint] ${message}\n`)
  process.exit(1)
}

function ensureLogDir() {
  if (!existsSync(LOG_DIR)) mkdirSync(LOG_DIR, { recursive: true })
}

function readEnvFile(file, key) {
  if (!existsSync(file)) return ''
  const text = readFileSync(file, 'utf8')
  for (const line of text.split(/\r?\n/)) {
    const m = line.match(new RegExp('^\\s*' + key + '=(.*)$'))
    if (m) return m[1].trim()
  }
  return ''
}

function setEnvFile(file, key, value) {
  if (!existsSync(file)) fail(`缺少 ${file}，请先初始化`)
  const text = readFileSync(file, 'utf8')
  const pattern = new RegExp('^\\s*' + key + '=.*$', 'm')
  const next = pattern.test(text)
    ? text.replace(pattern, `${key}=${value}`)
    : text.replace(/\s*$/, '') + `\n${key}=${value}\n`
  writeFileSync(file, next, 'utf8')
}

function findRagHelper() {
  const candidates = []
  if (process.env.RAG_HELPER_DIR) candidates.push(process.env.RAG_HELPER_DIR)
  const pointer = join(ROOT, '.rag-helper-dir')
  if (existsSync(pointer)) candidates.push(readFileSync(pointer, 'utf8').trim())
  candidates.push(join(ROOT, '..', 'rag_helper'))

  for (const dir of candidates) {
    if (dir && existsSync(join(dir, 'docker-compose.yml'))) return dir
  }
  fail('找不到 rag_helper 目录。请设置 RAG_HELPER_DIR，或在仓库根创建 .rag-helper-dir 写入路径。')
}

function pythonPath(ragDir) {
  const win = join(ragDir, '.venv', 'Scripts', 'python.exe')
  const posix = join(ragDir, '.venv', 'bin', 'python')
  if (existsSync(win)) return win
  if (existsSync(posix)) return posix
  fail(`找不到 rag_helper 的虚拟环境（${win} / ${posix}）。请先在 rag_helper 里创建 .venv。`)
}

function ensureRagEnv(ragDir) {
  const envFile = join(ragDir, '.env')
  const example = join(ragDir, '.env.example')
  if (!existsSync(envFile)) {
    if (!existsSync(example)) fail(`缺少 ${envFile} 与 .env.example`)
    writeFileSync(envFile, readFileSync(example))
    console.log('已生成 rag_helper/.env。')
  }
  const missing = ['OPENAI_API_KEY', 'DEEPSEEK_API_KEY', 'EMBEDDING_API_KEY'].filter((key) => {
    const v = readEnvFile(envFile, key)
    return !v || v === 'sk-xxx'
  })
  if (missing.length > 0) fail(`rag_helper 还差模型密钥：${missing.join(', ')}，请编辑 ${envFile}`)

  let key = readEnvFile(envFile, 'AGENT_GRPC_KEY')
  if (!key) {
    key = randomBytes(32).toString('hex')
    setEnvFile(envFile, 'AGENT_GRPC_KEY', key)
    console.log('已为 rag_helper 生成 AGENT_GRPC_KEY。')
  }
  return key
}

function syncAgentKeys(sharedKey) {
  const envFile = join(ROOT, '.env')
  if (!existsSync(envFile)) fail('缺少 ItsMyGo/.env，请先运行一次 npm run deploy 或手工创建')
  setEnvFile(envFile, 'AGENT_GRPC_KEY', sharedKey)
  setEnvFile(envFile, 'AGENT_IMPORT_KEY', sharedKey)
}

function dockerRunning() {
  const result = spawnSync('docker', ['info'], { stdio: 'ignore' })
  return result.status === 0
}

function startInfra() {
  console.log('==> 启动 dev-infra 中间件')
  const result = spawnSync(
    'docker',
    [
      'compose',
      '-f',
      join('dev-infra', 'docker-compose.yml'),
      '--env-file',
      join('dev-infra', '.env'),
      '--profile',
      'proxy',
      'up',
      '-d',
      '--wait',
      '--wait-timeout',
      '180',
    ],
    { cwd: ROOT, stdio: 'inherit' },
  )
  if (result.status !== 0) fail('dev-infra 启动失败（检查 Docker Desktop 与 dev-infra/.env）')
}

/** 停止 dev-infra 的全部容器（与启动时同一份 compose / profile，数据卷保留）。 */
function stopInfra() {
  if (!dockerRunning()) {
    console.log('Docker 未运行，dev-infra 容器不需要停止。')
    return
  }
  console.log('==> 停止 dev-infra 容器（MySQL/Redis/MinIO/RabbitMQ/Mongo/Milvus/Neo4j/nginx…）')
  const result = spawnSync(
    'docker',
    [
      'compose',
      '-f',
      join('dev-infra', 'docker-compose.yml'),
      '--env-file',
      join('dev-infra', '.env'),
      '--profile',
      'proxy',
      'down',
    ],
    { cwd: ROOT, stdio: 'inherit' },
  )
  if (result.status !== 0) {
    console.error('[dev:joint] dev-infra 停止失败，可手动执行：cd dev-infra && docker compose --env-file .env --profile proxy down')
  }
}

function initAgentKey(ragDir, sharedKey) {
  // 与容器版 agent-key-init 等价：把 AGENT_GRPC_KEY 写进 rag_helper 的 Mongo 用户表
  console.log('==> 初始化 rag_helper 访问密钥（Mongo 用户表）')
  const result = spawnSync(pythonPath(ragDir), ['-m', 'app.clients.mongo_user_clients', 'ensure', 'itsmygo', 'admin'], {
    cwd: ragDir,
    env: { ...process.env, RAG_AGENT_KEY: sharedKey },
    stdio: 'inherit',
  })
  if (result.status !== 0) fail('rag_helper 访问密钥初始化失败（检查 dev-infra 的 mongo 是否就绪）')
}

/**
 * 启动一个服务：由 service-runner 在独立控制台里拉起，
 * 输出同时写到控制台窗口和 .dev-logs/<name>.log。
 *
 * Windows 用 `start /wait` 开新控制台；外层 cmd 的 PID 记进 processes.json，
 * dev:joint:stop 的 taskkill /T 能把 cmd → runner → 服务整棵树收掉。
 * 只把少量非敏感环境覆盖传给 runner（JAVA_HOME / ITS_MYGO_BASE_URL），
 * 密钥类变量留在继承的进程环境里，不写进配置文件。
 */
function spawnService(name, command, args, options) {
  ensureLogDir()
  const logFile = join(LOG_DIR, `${name}.log`)
  const configFile = join(LOG_DIR, `runner-${name}.json`)
  const title = `ItsMyGo - ${name}`
  writeFileSync(configFile, JSON.stringify({
    logFile,
    title,
    cwd: options.cwd,
    command,
    args,
    env: options.env ?? {},
    unsetEnv: options.unsetEnv ?? [],
  }, null, 2))

  const runner = join(ROOT, 'scripts', 'service-runner.mjs')
  let child
  if (IS_WIN) {
    // 批处理里执行 start：为 runner 开独立控制台；/wait 让外层 cmd 一直活着，
    // 这样记录下来的 pid 才是整棵服务树的句柄。
    const starter = join(LOG_DIR, `start-${name}.cmd`)
    writeFileSync(starter, [
      '@echo off',
      `start "${title}" /wait "${process.execPath}" "${runner}" "${configFile}"`,
      '',
    ].join('\r\n'))
    child = spawn('cmd.exe', ['/d', '/s', '/c', starter], {
      cwd: ROOT,
      stdio: 'ignore',
      windowsHide: false,
      detached: true,
    })
  } else {
    // POSIX 下直接输出到 dev-joint 的终端（同样写日志文件）
    child = spawn(process.execPath, [runner, configFile], {
      cwd: ROOT,
      stdio: ['ignore', 'inherit', 'inherit'],
      detached: true, // 父进程退出后服务继续运行
    })
  }
  child.unref()
  return { pid: child.pid, logFile }
}

function windowsShell(commandLine) {
  return ['cmd.exe', ['/d', '/s', '/c', commandLine]]
}

function startApps(ragDir) {
  const py = pythonPath(ragDir)

  // 项目级 JDK：先读项目根 .env 的 JAVA_HOME，再退回环境变量 / PATH，但必须 17+。
  // 不直接信任机器上的 JAVA_HOME/PATH —— 本机 PATH 上是 Java 23、用户变量可能还是 8，
  // 靠它们等于靠运气；也不把 JRE_HOME 传给子进程（Tomcat 曾因此被引到 Java 8）。
  const java = resolveJavaHome({ envFileValue: readEnvFile(join(ROOT, '.env'), 'JAVA_HOME') })
  if (!java) {
    fail(`没有找到 JDK ${MIN_JAVA_MAJOR}+。请在项目根 .env 里设置 JAVA_HOME（例如本机的 JDK 17 路径），`
      + '不要依赖用户环境变量；PATH 里的 java 也必须是 17+。')
  }
  console.log(`==> 使用 JDK：${java.home}（Java ${java.major}）`)

  const started = {}

  console.log('==> 启动 rag_helper 三个进程（venv）')
  // 客服工具回调 Java 统一走 nginx 固定入口（PROXY_PORT），rag_helper 不感知后端真实端口；
  // 同名进程环境变量优先于它自己的 .env。
  const ragEnv = { ITS_MYGO_BASE_URL: `http://127.0.0.1:${PROXY_PORT}` }
  for (const [name, module] of [
    ['rag-import', 'app.entrypoints.import_http'],
    ['rag-chat', 'app.entrypoints.agent_http'],
    ['rag-grpc', 'app.agent.api.grpc_service'],
  ]) {
    const { pid, logFile } = spawnService(name, py, ['-m', module], { cwd: ragDir, env: ragEnv })
    started[name] = { pid, logFile }
  }

  console.log('==> 启动 ItsMyGo 后端（mvnw spring-boot:run）')
  {
    const [cmd, args] = IS_WIN
      ? windowsShell('.\\mvnw.cmd -o spring-boot:run')
      : ['./mvnw', ['-o', 'spring-boot:run']]
    const { pid, logFile } = spawnService('backend', cmd, args, {
      cwd: ROOT,
      env: { JAVA_HOME: java.home },
      unsetEnv: ['JRE_HOME'],
    })
    started.backend = { pid, logFile }
  }

  console.log('==> 启动 ItsMyGo 前端（Vite）')
  {
    const [cmd, args] = IS_WIN
      ? windowsShell('npm --prefix frontend run dev')
      : ['npm', ['--prefix', 'frontend', 'run', 'dev']]
    const { pid, logFile } = spawnService('frontend', cmd, args, { cwd: ROOT })
    started.frontend = { pid, logFile }
  }

  return started
}

async function waitHttp(name, url, timeoutMs = 180000) {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    try {
      const res = await fetch(url, { signal: AbortSignal.timeout(3000) })
      if (res.ok || res.status === 404) return true
    } catch {
      // 还没起来
    }
    await new Promise((r) => setTimeout(r, 1000))
  }
  return false
}

function waitTcp(name, port, timeoutMs = 120000) {
  return new Promise((resolve) => {
    const deadline = Date.now() + timeoutMs
    const attempt = () => {
      const socket = net.connect({ host: '127.0.0.1', port })
      socket.once('connect', () => {
        socket.destroy()
        resolve(true)
      })
      socket.once('error', () => {
        socket.destroy()
        if (Date.now() > deadline) resolve(false)
        else setTimeout(attempt, 1000)
      })
    }
    attempt()
  })
}

function isPidAlive(pid) {
  if (!pid) return false
  if (IS_WIN) {
    const result = spawnSync('tasklist', ['/FI', `PID eq ${pid}`, '/NH'], { encoding: 'utf8' })
    return result.status === 0 && result.stdout.includes(String(pid))
  }
  try {
    process.kill(pid, 0)
    return true
  } catch {
    return false
  }
}

function loadPids() {
  if (!existsSync(PID_FILE)) return null
  try {
    return JSON.parse(readFileSync(PID_FILE, 'utf8'))
  } catch {
    return null
  }
}

function savePids(data) {
  ensureLogDir()
  writeFileSync(PID_FILE, JSON.stringify(data, null, 2), 'utf8')
}

async function commandUp() {
  if (!dockerRunning()) fail('Docker Desktop 未启动')
  const existing = loadPids()
  if (existing && Object.values(existing.services ?? {}).some((s) => isPidAlive(s?.pid))) {
    fail('开发环境看起来已经在运行。先执行 npm run dev:joint:stop，或用 npm run dev:joint:status 查看。')
  }

  const ragDir = findRagHelper()
  const sharedKey = ensureRagEnv(ragDir)
  syncAgentKeys(sharedKey)
  startInfra()
  initAgentKey(ragDir, sharedKey)

  const services = startApps(ragDir)
  savePids({ startedAt: new Date().toISOString(), ragDir, services })

  const checks = [
    ['backend', SERVICES.backend.health],
    ['frontend', SERVICES.frontend.health],
    ['rag-chat', SERVICES['rag-chat'].health],
  ]
  for (const [name, url] of checks) {
    const ok = await waitHttp(name, url)
    if (!ok) {
      console.error(`[dev:joint] ${SERVICES[name].label} 启动超时，查看 .dev-logs/${name}.log`)
      process.exit(1)
    }
  }
  for (const [name, port] of [
    ['rag-import', 8001],
    ['rag-grpc', 8003],
  ]) {
    const ok = await waitTcp(name, port)
    if (!ok) {
      console.error(`[dev:joint] ${SERVICES[name].label} 端口 ${port} 未就绪，查看 .dev-logs/${name}.log`)
      process.exit(1)
    }
  }

  console.log('\n开发环境（联合）已启动：')
  console.log(`  统一入口       http://localhost:${PROXY_PORT}（nginx：/ → 前端、/api 与 /internal → 后端、图片 → MinIO）`)
  console.log('  ItsMyGo 前端   http://localhost:5173（直连仅调试用）')
  console.log(`  ItsMyGo 后端   http://localhost:${BACKEND_PORT}/api/health（直连仅调试用）`)
  console.log('  rag_helper     8001 导入 / 8002 chat / 8003 gRPC')
  console.log('  日志          每个服务窗口实时显示，同时写入 .dev-logs/*.log')
  console.log('停止应用进程与 dev-infra 容器：npm run dev:joint:stop（数据卷保留）')
}

function killTree(pid) {
  if (!pid) return
  if (IS_WIN) {
    spawnSync('taskkill', ['/PID', String(pid), '/T', '/F'], { stdio: 'ignore' })
  } else {
    try {
      process.kill(-pid, 'SIGTERM')
    } catch {
      try {
        process.kill(pid, 'SIGTERM')
      } catch {
        // 已退出
      }
    }
  }
}

function commandStop() {
  const data = loadPids()
  if (!data) {
    console.log('没有找到 .dev-logs/processes.json，可能不是 dev:joint 启动的；为免误停共用中间件，不执行 docker compose down。')
    return
  }
  for (const [name, service] of Object.entries(data.services ?? {})) {
    if (isPidAlive(service.pid)) {
      killTree(service.pid)
      console.log(`已停止 ${name}（pid ${service.pid}）`)
    }
  }
  rmSync(PID_FILE, { force: true })
  stopInfra()
  console.log('应用进程与 dev-infra 容器已停止（数据卷保留）。')
}

async function commandStatus() {
  const data = loadPids()
  if (!data) {
    console.log('未通过 dev:joint 启动（无 .dev-logs/processes.json）。')
  } else {
    console.log(`启动时间：${data.startedAt}`)
    console.log(`rag_helper：${data.ragDir}`)
    for (const [name, service] of Object.entries(data.services ?? {})) {
      const alive = isPidAlive(service.pid)
      console.log(`  ${alive ? '✔' : '✘'} ${name.padEnd(10)} pid=${service.pid}`)
    }
  }

  const probes = [
    ['ItsMyGo 后端', SERVICES.backend.health],
    ['ItsMyGo 前端', SERVICES.frontend.health],
    ['rag_helper chat', SERVICES['rag-chat'].health],
  ]
  for (const [label, url] of probes) {
    const ok = await waitHttp(label, url, 3000)
    console.log(`  ${ok ? '✔' : '✘'} ${label}：${url}`)
  }
  for (const [label, port] of [
    ['rag_helper 导入', 8001],
    ['rag_helper gRPC', 8003],
  ]) {
    const ok = await waitTcp(label, port, 2000)
    console.log(`  ${ok ? '✔' : '✘'} ${label}：127.0.0.1:${port}`)
  }
  const ps = spawnSync('docker', ['compose', '-f', join('dev-infra', 'docker-compose.yml'), '--env-file', join('dev-infra', '.env'), 'ps', '--format', 'table {{.Name}}\t{{.Status}}'], {
    cwd: ROOT,
    encoding: 'utf8',
  })
  if (ps.status === 0 && ps.stdout.trim()) {
    console.log('\ndev-infra 中间件：')
    console.log(ps.stdout.trim())
  }
}

const command = (process.argv[2] ?? 'up').toLowerCase()
switch (command) {
  case 'up':
  case 'start':
    await commandUp()
    break
  case 'stop':
    commandStop()
    break
  case 'status':
    await commandStatus()
    break
  case 'help':
  case '-h':
  case '--help':
    console.log(`开发环境联合启动

  npm run dev:joint           启动中间件 + ItsMyGo 前后端 + rag_helper 三个进程
  npm run dev:joint:stop      停止应用进程，并 down 掉 dev-infra 容器（数据卷保留）
  npm run dev:joint:status    查看进程与健康状态

rag_helper 目录：RAG_HELPER_DIR / 仓库根 .rag-helper-dir / 默认 ../rag_helper
日志：.dev-logs/`)
    break
  default:
    fail(`未知命令：${command}（可用 up / stop / status）`)
}
