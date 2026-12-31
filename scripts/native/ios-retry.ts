// Decides what a second iPhone test run repeats, and reports what it changed. Used by e2e.sh on GitHub.
//   node scripts/native/ios-retry.ts plan <first.xcresult>                    prints xcodebuild arguments
//   node scripts/native/ios-retry.ts report <first.xcresult> <retry.xcresult> writes the warnings and the job summary
import { execFileSync } from 'node:child_process'
import { appendFileSync } from 'node:fs'

type Node = { nodeType: string; name: string; nodeIdentifierURL?: string; result?: string; children?: Node[] }

const nodesOf = (nodes: Node[], type: string): Node[] =>
  nodes.flatMap(node => node.nodeType === type ? [node] : nodesOf(node.children ?? [], type))

/** Every test in a result bundle, by the name xcodebuild takes: target/class/test. */
function testsIn(bundle: string) {
  const json = execFileSync('xcrun', ['xcresulttool', 'get', 'test-results', 'tests', '--path', bundle], { encoding: 'utf8', maxBuffer: 2 ** 28 })
  const { testNodes } = JSON.parse(json) as { testNodes: Node[] }
  return new Map(nodesOf(testNodes, 'Test Case').map(test => {
    // test://com.apple.xcode/<project>/<target>/<class>/<test>
    const name = new URL(test.nodeIdentifierURL!).pathname.split('/').slice(2).join('/')
    return [name, { result: test.result, error: nodesOf([test], 'Failure Message')[0]?.name ?? 'No error was recorded.' }]
  }))
}

const [mode, firstBundle, retryBundle] = process.argv.slice(2)
const first = testsIn(firstBundle)
const failed = [...first].filter(([, test]) => test.result === 'Failed')

if (mode === 'plan') {
  // Nothing to print when no test failed: a broken build or simulator is not a test to retry.
  // Skipping what passed, rather than naming what failed, also runs the tests a crash kept from starting.
  if (failed.length) {
    for (const [name, { result }] of first) if (result === 'Passed' || result === 'Skipped') console.log(`-skip-testing:${name}`)
    for (const [name] of failed) console.error(`Trying again: ${name}`)
  } else process.exitCode = 1
} else {
  const retry = testsIn(retryBundle)
  const escape = (text: string) => text.replaceAll('%', '%25').replaceAll('\r', '%0D').replaceAll('\n', '%0A')
  let summary = '### iPhone tests that needed a second try\n\n'
  for (const [name, { error }] of failed) {
    const passed = retry.get(name)?.result === 'Passed'
    if (passed) console.log(`::warning title=iPhone test passed on its second try::${escape(`${name}: ${error}`)}`)
    // The job may only succeed when each failed test really passed.
    else process.exitCode = 1
    summary += `- **${name}** ${passed ? 'passed on its second try' : 'did not pass on its second try either'}. First error:\n\n  \`\`\`\`text\n  ${error.replaceAll('\n', '\n  ')}\n  \`\`\`\`\n`
  }
  if (process.env.GITHUB_STEP_SUMMARY) appendFileSync(process.env.GITHUB_STEP_SUMMARY, summary)
  if (process.env.GITHUB_OUTPUT) appendFileSync(process.env.GITHUB_OUTPUT, 'retried=true\n')
}
