import { createApp } from '../../server/index.ts'

// The production server encrypts real Web Push payloads. End tests at the
// delivery boundary so no synthetic subscriptions ever reach a vendor.
const server = createApp({dataDir:process.env.DATA_DIR!,pushTransport:async () => 201})
server.listen(Number(process.env.PORT),'127.0.0.1', () => console.log('listening on 127.0.0.1:' + process.env.PORT))
process.on('SIGTERM', () => { server.close(); server.closeAllConnections() })
