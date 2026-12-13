export type Pairing = { kind: 'setup' | 'caregiver' | 'device' | 'join', code: string }

// Keep the secret out of HTTP requests, proxy logs and referrers. Older clients
// understand #join and safely ignore the hint about which form to show.
export function pairingLink(origin: string, { kind, code }: Pairing) {
  const action = kind === 'setup' ? 'setup' : 'join'
  const hint = kind === 'device' || kind === 'caregiver' ? '&as=' + kind : ''
  return origin + '/#' + action + '=' + code + hint
}

export function readPairing(text: string, origin: string): Pairing | undefined {
  if (!text.startsWith(origin + '/#')) return
  const match = /^(setup|join)=([A-HJ-NP-Z2-9]{4}(?:-[A-HJ-NP-Z2-9]{4}){3})(?:&as=(caregiver|device))?$/.exec(text.slice(origin.length + 2))
  if (!match) return
  const [, action, code, hint] = match
  if (action === 'setup') return hint ? undefined : { kind: 'setup', code }
  return { kind: hint === 'device' || hint === 'caregiver' ? hint : 'join', code }
}
