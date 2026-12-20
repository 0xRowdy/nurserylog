import { createRoot } from 'react-dom/client'
import '@fontsource-variable/figtree'
import '@fontsource-variable/nunito'
import './styles.css'
import App from './App.tsx'

createRoot(document.getElementById('root')!).render(<App />)

if (import.meta.env.PROD && import.meta.env.VITE_DEMO_ONLY !== 'true' && 'serviceWorker' in navigator) {
  navigator.serviceWorker.register('/service-worker.js').catch(() => {
    // Browsers with service workers disabled still work while connected.
  })
}
