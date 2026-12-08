#!/usr/bin/env node
/**
 * 给测试库批量造普通顾客账号（默认 5000 个）。
 *
 * 项目约定：造数据只连测试库 its_mygo_test，开发库 its_mygo 禁止读写。
 * 用法：
 *   npm run seed:users            # 5000 个
 *   npm run seed:users -- 100     # 自定义数量（试跑用）
 *
 * 实现：拼出多行 INSERT ... ON DUPLICATE KEY UPDATE 的 SQL，通过 docker exec
 * 交给共用 mysql 容器里的 mysql 客户端执行。不依赖 Node 的 MySQL 驱动；
 * 数据库密码留在容器内展开（$MYSQL_ROOT_PASSWORD），不出现在宿主机命令行。
 *
 * 账号规则：user00001 ~ userXXXXX；密码统一 Test@123456（测试数据，BCrypt 哈希
 * 见下面的常量）；角色 CUSTOMER、状态正常、昵称「测试用户XXXXX」。
 * 可重复执行：用户名已存在则跳过，不会重复插入。
 */
import { spawnSync } from 'node:child_process'

const COUNT = Number(process.argv[2] ?? 5000)
if (!Number.isInteger(COUNT) || COUNT <= 0) {
  console.error('用法：npm run seed:users -- [数量]')
  process.exit(1)
}

const DB = 'its_mygo_test'
// 明文 Test@123456 的 BCrypt 哈希（Spring BCryptPasswordEncoder 生成；测试数据专用）
const PASSWORD_HASH = '$2a$10$StXkCN.P4KRFt9tBTgZzoOg7tBtmFjU1HL2sihQ7EVqe6atFEf8/S'
const CHUNK_SIZE = 500

/**
 * 在共用 mysql 容器里执行 SQL。
 * extraArgs 传给容器内的 mysql 客户端（如 ['-N', '-e', 'SELECT ...']）；
 * 不传时从标准输入读 SQL。
 */
function dockerMysql(extraArgs, input) {
  const clientArgs = [
    '-uroot', '-p"$MYSQL_ROOT_PASSWORD"',
    '--default-character-set=utf8mb4',
    ...extraArgs,
    DB,
  ].join(' ')
  const result = spawnSync('docker', ['exec', '-i', 'mysql', 'sh', '-c', `mysql ${clientArgs}`], {
    input,
    encoding: 'utf8',
  })
  if (result.error) {
    console.error(`docker 调用失败：${result.error.message}（确认 Docker Desktop 与 mysql 容器在运行）`)
    process.exit(1)
  }
  if (result.status !== 0) {
    console.error(result.stderr.trim() || result.stdout.trim())
    process.exit(1)
  }
  return result.stdout
}

function queryValue(sql) {
  return dockerMysql(['-N', '-e', `"${sql}"`]).trim()
}

/** 生成 [start, end] 区间的多行 VALUES 片段。 */
function buildRows(start, end) {
  const rows = []
  for (let i = start; i <= end; i += 1) {
    const seq = String(i).padStart(5, '0')
    // users 表没有邮箱；手机号用 138 + 8 位序号，保证唯一可读
    const phone = `138${seq.padStart(8, '0')}`
    rows.push(`('user${seq}', '${PASSWORD_HASH}', '测试用户${seq}', '${phone}', 'CUSTOMER', 1)`)
  }
  return rows
}

const before = Number(queryValue('SELECT COUNT(*) FROM users'))
console.log(`测试库 ${DB} 现有用户 ${before} 个，开始写入 ${COUNT} 个…`)

for (let start = 1; start <= COUNT; start += CHUNK_SIZE) {
  const end = Math.min(start + CHUNK_SIZE - 1, COUNT)
  const rows = buildRows(start, end).join(',\n')
  // id = id 是空更新：用户名已存在就跳过；其他错误（字段超长等）照常报错
  const sql = `INSERT INTO users (username, password, nickname, phone, role, status)\nVALUES\n${rows}\nON DUPLICATE KEY UPDATE id = id;\n`
  dockerMysql([], sql)
  console.log(`  已提交 ${end}/${COUNT}`)
}

const seeded = Number(queryValue("SELECT COUNT(*) FROM users WHERE username LIKE 'user%'"))
const after = Number(queryValue('SELECT COUNT(*) FROM users'))
console.log(`完成：本次新增 ${after - before} 个；测试库共 ${after} 个用户（user 前缀 ${seeded} 个）。`)
console.log('登录验证：user00001 / Test@123456')
