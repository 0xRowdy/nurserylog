import { execFileSync } from 'node:child_process'

export default function build() {
  execFileSync('npm', ['run', 'build'], { stdio: 'inherit' })
}
