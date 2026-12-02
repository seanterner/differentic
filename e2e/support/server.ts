// Starts the packaged Differentic jar as a real child process. A handle can stop the process and
// start a new one on the same port and trace directory, so a page keeps its origin across restarts.

import { spawn, type ChildProcess } from 'node:child_process'
import { createWriteStream, existsSync, mkdtempSync } from 'node:fs'
import { createServer } from 'node:net'
import { tmpdir } from 'node:os'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath } from 'node:url'

export const REPO_ROOT = resolve(dirname(fileURLToPath(import.meta.url)), '..', '..')
export const JAR = process.env.DIFFERENTIC_JAR ?? join(REPO_ROOT, 'backend', 'build', 'libs', 'differentic-0.1.0-SNAPSHOT.jar')

export interface ServerOptions {
  /** Fixed port; a free port is chosen when omitted. */
  port?: number
  /** Trace root; a new temporary directory when omitted. */
  traceDir?: string
  /** Extra Spring Boot arguments, such as `--differentic.cache.ttl=1s`. */
  args?: string[]
  startupTimeoutMs?: number
}

export interface ServerHandle {
  readonly url: string
  readonly port: number
  readonly traceDir: string
  readonly logFile: string
  /** Number of processes started by this handle, including the current one. */
  readonly generation: number
  /** Stops the current process and waits for it to exit. */
  stop(): Promise<void>
  /** Stops the current process, if any, and starts a new one on the same port and trace directory. */
  restart(args?: string[]): Promise<void>
}

export async function freePort(): Promise<number> {
  return new Promise((resolvePort, reject) => {
    const probe = createServer()
    probe.unref()
    probe.on('error', reject)
    probe.listen(0, '127.0.0.1', () => {
      const address = probe.address()
      probe.close(() => (typeof address === 'object' && address ? resolvePort(address.port) : reject(new Error('no port'))))
    })
  })
}

function javaExecutable(): string {
  return process.env.JAVA_HOME ? join(process.env.JAVA_HOME, 'bin', 'java') : 'java'
}

async function waitUntilServing(url: string, child: ChildProcess, timeoutMs: number): Promise<void> {
  const deadline = Date.now() + timeoutMs
  while (Date.now() < deadline) {
    if (child.exitCode !== null) throw new Error(`Differentic exited with code ${child.exitCode} during startup`)
    try {
      const response = await fetch(url)
      if (response.ok) return
    } catch {
      // Not listening yet.
    }
    await new Promise((done) => setTimeout(done, 200))
  }
  throw new Error(`Differentic did not serve ${url} within ${timeoutMs} ms`)
}

export async function startServer(options: ServerOptions = {}): Promise<ServerHandle> {
  if (!existsSync(JAR)) {
    throw new Error(`Packaged jar not found at ${JAR}. Run \`npm run jar\` (or \`./gradlew :backend:bootJar\`) first.`)
  }
  const port = options.port ?? (await freePort())
  const traceDir = options.traceDir ?? mkdtempSync(join(tmpdir(), 'differentic-e2e-trace-'))
  const logFile = join(traceDir, 'server.log')
  const url = `http://localhost:${port}/`
  const log = createWriteStream(logFile, { flags: 'a' })
  let child: ChildProcess | null = null
  let generation = 0

  const launch = async (args: string[]) => {
    generation++
    log.write(`\n=== process ${generation} ===\n`)
    const started = spawn(
      javaExecutable(),
      ['-jar', JAR, `--server.port=${port}`, `--differentic.trace.dir=${traceDir}`, ...args],
      { cwd: traceDir, stdio: ['ignore', 'pipe', 'pipe'] },
    )
    started.stdout?.pipe(log, { end: false })
    started.stderr?.pipe(log, { end: false })
    child = started
    await waitUntilServing(url, started, options.startupTimeoutMs ?? 60_000)
  }

  const stop = async () => {
    const current = child
    child = null
    if (!current || current.exitCode !== null) return
    await new Promise<void>((done) => {
      const killer = setTimeout(() => current.kill('SIGKILL'), 15_000)
      current.once('exit', () => {
        clearTimeout(killer)
        done()
      })
      current.kill('SIGTERM')
    })
  }

  await launch(options.args ?? [])
  return {
    url,
    port,
    traceDir,
    logFile,
    get generation() {
      return generation
    },
    stop,
    async restart(args = options.args ?? []) {
      await stop()
      await launch(args)
    },
  }
}
