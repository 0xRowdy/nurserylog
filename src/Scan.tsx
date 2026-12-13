import { useEffect, useEffectEvent, useRef, useState } from 'react'
import { Image, ScanQrCode } from 'lucide-react'
import { readPairing, type Pairing } from '../shared/pairing.ts'

const decoder = () => import('qr/decode.js').then(module => module.default)

// Decode bounded frames on this device. No camera or photo data goes to the server.
function pixels(source: HTMLVideoElement | ImageBitmap, canvas: HTMLCanvasElement) {
  const video = source instanceof HTMLVideoElement
  const width = video ? source.videoWidth : source.width
  const height = video ? source.videoHeight : source.height
  const scale = Math.min(1, (video ? 850 : 1500) / Math.max(width, height))
  canvas.width = Math.round(scale * width)
  canvas.height = Math.round(scale * height)
  const ctx = canvas.getContext('2d', {willReadFrequently:true})!
  ctx.drawImage(source, 0, 0, canvas.width, canvas.height)
  return ctx.getImageData(0, 0, canvas.width, canvas.height)
}

export default function Scan({ setup, onRead, onManual }: {
  setup: boolean, onRead: (pairing: Pairing) => void, onManual: () => void
}) {
  const video = useRef<HTMLVideoElement>(null)
  const [camera, setCamera] = useState(false)
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState('')

  function accept(value: string) {
    const pairing = readPairing(value, location.origin)
    if (!pairing) setError('Use an OpenBabyBuddy QR code for ' + location.host + '.')
    else if (setup !== (pairing.kind === 'setup')) setError(setup
      ? 'Scan the setup QR code from your server first.'
      : 'This family is already set up. Scan a new QR code from Family.')
    else onRead(pairing)
  }

  const onFrame = useEffectEvent(accept)
  useEffect(() => {
    if (!camera) return
    const player = video.current!
    let stream: MediaStream | undefined
    let timer: number | undefined
    let closed = false
    function stop() {
      closed = true
      clearInterval(timer)
      stream?.getTracks().forEach(track => track.stop())
      player.srcObject = null
    }
    function hide() {
      if (document.hidden) { stop(); setCamera(false) }
    }
    async function open() {
      try {
        stream = await navigator.mediaDevices.getUserMedia({ video: { facingMode: { ideal: 'environment' } }, audio: false })
        if (closed) return stop()
        player.srcObject = stream
        const [decode] = await Promise.all([decoder(), player.play()])
        if (closed) return
        const canvas = document.createElement('canvas')
        timer = window.setInterval(() => {
          if (player.readyState < 2) return
          let result: string
          try { result = decode(pixels(player, canvas)) }
          catch { return } // No readable QR in this frame.
          stop()
          setCamera(false)
          onFrame(result)
        }, 160)
      } catch {
        if (closed) return
        stop()
        setCamera(false)
        setError('Camera unavailable. Allow camera access over HTTPS, choose an image or enter the code.')
      }
    }
    document.addEventListener('visibilitychange', hide)
    void open()
    return () => { stop(); document.removeEventListener('visibilitychange', hide) }
  }, [camera])

  async function readImage(file: File) {
    setBusy(true)
    setError('')
    let image: ImageBitmap | undefined
    try {
      image = await createImageBitmap(file)
      const decode = await decoder()
      accept(decode(pixels(image, document.createElement('canvas'))))
    } catch {
      setError('Couldn’t read a QR code. Try a clearer image or enter the code.')
    } finally {
      image?.close()
      setBusy(false)
    }
  }

  return <div className="stack welcome-actions">
    {camera ? <>
      <video className="scan-video" ref={video} playsInline muted aria-label="QR code camera"/>
      <button className="button secondary" onClick={() => setCamera(false)}>Stop camera</button>
    </> : <>
      <button className="button" disabled={busy} onClick={() => {setError(''); setCamera(true)}}><ScanQrCode size={20}/>Scan QR code</button>
      <label className="photo-button"><Image size={19}/>{busy ? 'Reading…' : 'Choose a QR image'}
        <input type="file" accept="image/*" disabled={busy} onChange={e => {
          const file = e.target.files?.[0]
          e.target.value = ''
          if (file) void readImage(file)
        }}/>
      </label>
    </>}
    {error && <div className="error" role="alert">{error}</div>}
    <button className="text-button" disabled={busy} onClick={onManual}>Enter a code instead</button>
  </div>
}
