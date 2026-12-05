/**
 * 项目级 JDK 解析（供 scripts/dev-joint.mjs 使用）
 *
 * 优先级：项目根 .env 的 JAVA_HOME → 进程环境变量 JAVA_HOME → PATH 里的 java。
 * 每个候选都要校验「bin/java 存在且主版本 >= 17」，不合规直接跳过 ——
 * 机器上同时装着 Java 8/11/17/23 时不会被 PATH 顺序或 JRE_HOME 之类的变量带偏。
 * 这也是「项目级」的含义：要跑项目就在 .env 里写清楚用哪个 JDK，而不是靠某台机器的环境。
 */
import { spawnSync } from 'node:child_process'
import { existsSync } from 'node:fs'
import { dirname, join } from 'node:path'

export const MIN_JAVA_MAJOR = 17
const IS_WIN = process.platform === 'win32'

function javaExeIn(home) {
  const exe = join(home, 'bin', IS_WIN ? 'java.exe' : 'java')
  return existsSync(exe) ? exe : ''
}

/** 读 `java -version` 的主版本号；Java 8 输出 "1.8.0_201"，9+ 输出 "17.0.14" */
export function javaMajor(exe) {
  const result = spawnSync(exe, ['-version'], { encoding: 'utf8' })
  const text = `${result.stderr || ''}${result.stdout || ''}`
  const match = text.match(/version "(\d+)(?:\.(\d+))?/)
  if (!match) return 0
  const first = Number(match[1])
  return first === 1 ? Number(match[2] || 0) : first
}

/** 合法则返回该 home，否则返回空串 */
export function validJavaHome(home) {
  if (!home) return ''
  const exe = javaExeIn(home)
  if (!exe) return ''
  return javaMajor(exe) >= MIN_JAVA_MAJOR ? home : ''
}

/** PATH 里所有 java 反推出来的候选 JDK 目录（javapath 这类伪目录会被 validJavaHome 过滤） */
function pathJavaHomes() {
  if (!IS_WIN) return []
  const where = spawnSync('where', ['java'], { encoding: 'utf8' })
  if (where.status !== 0) return []
  return where.stdout
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter(Boolean)
    .map((exe) => dirname(dirname(exe)))
}

/**
 * 解析出可用的 JDK。
 * @param {{ envFileValue?: string, env?: NodeJS.ProcessEnv }} options
 * @returns {{ home: string, major: number } | null}
 */
export function resolveJavaHome({ envFileValue = '', env = process.env } = {}) {
  const candidates = [envFileValue, env.JAVA_HOME, ...pathJavaHomes()]
  for (const candidate of candidates) {
    const home = validJavaHome(candidate)
    if (home) {
      return { home, major: javaMajor(javaExeIn(home)) }
    }
  }
  return null
}
