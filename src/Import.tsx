import { useEffect, useMemo, useRef, useState, type ChangeEvent } from 'react'
import { unzipSync } from 'fflate'
import { AlertCircle, Check, SlidersHorizontal, Upload, Users } from 'lucide-react'
import {
  importSources,
  parseImportFiles,
  suggestColumnMap,
  type ColumnMap,
  type ImportFile,
  type ImportSource,
} from '../shared/import.ts'
import { kinds, type Entry, type EntryInput, type Units } from '../shared/types.ts'
import { shortDate, time } from '../shared/format.ts'
import { CareIcon, labels, summary } from './entries.tsx'

const maxSelectionFiles = 50
const maxZipFiles = 200
const maxTotalBytes = 50 * 1024 * 1024
const decoder = new TextDecoder('utf-8')

const sourceName = (id: ImportSource) => importSources.find(s => s.id === id)?.name ?? id

const mappingFields: readonly [Exclude<keyof ColumnMap, 'defaultKind'>, string][] = [
  ['type', 'Activity / type'],
  ['date', 'Date (if separate)'],
  ['start', 'Start time'],
  ['end', 'End time'],
  ['duration', 'Duration'],
  ['subtype', 'Subtype / status'],
  ['amount', 'Amount / volume'],
  ['unit', 'Unit'],
  ['side', 'Side'],
  ['detail', 'Title / details'],
  ['note', 'Notes'],
]

async function readSelectedFiles(selected: File[]): Promise<{ files: ImportFile[], label: string }> {
  if (selected.length > maxSelectionFiles) {
    throw new Error(`Select up to ${maxSelectionFiles} files at a time.`)
  }
  let rawBytes = 0
  for (const file of selected) {
    rawBytes += file.size
    if (file.size > maxTotalBytes || rawBytes > maxTotalBytes) {
      throw new Error('Selected files exceed the 50 MB browser import limit.')
    }
  }

  const files: ImportFile[] = []
  const names: string[] = []
  let expandedBytes = 0

  for (const file of selected) {
    names.push(file.name)
    if (file.name.toLowerCase().endsWith('.zip')) {
      const bytes = new Uint8Array(await file.arrayBuffer())
      let matchedFiles = 0
      let headerBytes = 0
      let limitError = ''
      let extracted: Record<string, Uint8Array>
      try {
        extracted = unzipSync(bytes, {
          filter(member) {
            const base = member.name.split('/').pop() ?? ''
            if (!base || base.startsWith('.') || member.name.includes('__MACOSX/') || !/\.(csv|json)$/i.test(base)) {
              return false
            }
            matchedFiles++
            if (matchedFiles > maxZipFiles) {
              limitError = 'This ZIP contains too many files to import at once.'
              return false
            }
            headerBytes += member.originalSize
            if (member.originalSize > maxTotalBytes || expandedBytes + headerBytes > maxTotalBytes) {
              limitError = 'This ZIP archive expands beyond the 50 MB browser import limit.'
              return false
            }
            return true
          },
        })
      } catch {
        throw new Error(`Could not unzip ${file.name}. Make sure it is a valid ZIP archive.`)
      }
      if (limitError) throw new Error(limitError)
      for (const [name, data] of Object.entries(extracted)) {
        expandedBytes += data.byteLength
        if (expandedBytes > maxTotalBytes) {
          throw new Error('This ZIP archive expands beyond the 50 MB browser import limit.')
        }
        files.push({ name, text: decoder.decode(data) })
      }
    } else {
      expandedBytes += file.size
      if (expandedBytes > maxTotalBytes) {
        throw new Error('Selected files exceed the 50 MB browser import limit.')
      }
      files.push({ name: file.name, text: await file.text() })
    }
  }

  const label = names.length === 1
    ? `${names[0]}${files.length > 1 ? ` (${files.length} files)` : ''}`
    : `${names.length} files selected`
  return { files, label }
}

export default function ImportSheet({ existing, defaultUnits, busy, importError, onImport }: {
  existing: readonly Entry[]
  defaultUnits: Units
  busy: boolean
  importError?: string
  onImport: (entries: EntryInput[]) => Promise<{ imported: number, skipped: number }>
}) {
  const [source, setSource] = useState<ImportSource>('auto')
  const [units, setUnits] = useState<Units>(defaultUnits)
  const [files, setFiles] = useState<ImportFile[]>([])
  const [fileLabel, setFileLabel] = useState('')
  const [fileGen, setFileGen] = useState(0)
  const [mapping, setMapping] = useState<ColumnMap>()
  const [mappingOpen, setMappingOpen] = useState(false)
  const [selectedChild, setSelectedChild] = useState('')
  const [readError, setReadError] = useState('')
  const [status, setStatus] = useState('')
  const readSeq = useRef(0)

  const guide = importSources.find(s => s.id === source) ?? importSources[0]!

  const preview = useMemo(() => {
    if (!files.length) return undefined
    return parseImportFiles(files, {
      source,
      units,
      existing,
      mapping,
      child: selectedChild || undefined,
    })
  }, [files, source, units, existing, mapping, selectedChild])

  // Open Column mapping automatically only when a newly loaded file or changed source needs it.
  useEffect(() => {
    if (preview) setMappingOpen(preview.needsMapping)
  }, [fileGen, source])

  const effectiveMapping = useMemo(() => {
    if (mapping) return mapping
    return preview?.csvHeaders.length ? suggestColumnMap(preview.csvHeaders) : {}
  }, [mapping, preview?.csvHeaders])

  async function onFiles(event: ChangeEvent<HTMLInputElement>) {
    const selected = Array.from(event.target.files ?? [])
    event.target.value = ''
    if (!selected.length) return
    const seq = ++readSeq.current
    setReadError('')
    setStatus('Reading files…')
    try {
      const result = await readSelectedFiles(selected)
      if (readSeq.current !== seq) return
      if (!result.files.length) {
        setReadError('No CSV or JSON files were found in that selection.')
        return
      }
      setFiles(result.files)
      setFileLabel(result.label)
      setMapping(undefined)
      setSelectedChild('')
      setFileGen(n => n + 1)
    } catch (e) {
      if (readSeq.current !== seq) return
      setReadError(e instanceof Error ? e.message : 'Could not read the selected file.')
    } finally {
      if (readSeq.current === seq) setStatus('')
    }
  }

  function updateMap(key: keyof ColumnMap, value: string) {
    setMapping({ ...effectiveMapping, [key]: value || undefined })
  }

  async function commit() {
    if (!preview?.entries.length || preview.needsChildSelection) return
    setReadError('')
    setStatus('Importing entries…')
    try {
      await onImport(preview.entries)
    } finally {
      setStatus('')
    }
  }

  const sampleEntries = preview?.entries.slice(0, 5) ?? []
  const countList = preview ? kinds.filter(k => (preview.counts[k] ?? 0) > 0) : []
  const activeError = readError || importError

  return <div className="stack prose import-sheet">
    <p>Move your baby’s history from another tracking app into OpenBabyBuddy. Files are read locally in your browser so you can review everything before saving.</p>

    <div className="fields import-controls">
      <label>Source app
        <select value={source} disabled={busy} onChange={e => { setSource(e.target.value as ImportSource); setMapping(undefined) }}>
          {importSources.map(item => <option key={item.id} value={item.id}>{item.name}</option>)}
        </select>
      </label>
      <label>Default units
        <select value={units} disabled={busy} onChange={e => setUnits(e.target.value as Units)}>
          <option value="us">US · oz, lb, °F</option>
          <option value="metric">Metric · ml, kg, °C</option>
        </select>
      </label>
    </div>

    <div className="import-guide">
      <strong>{guide.name} <small>({guide.formats})</small></strong>
      <p>{guide.exportSteps}</p>
      {guide.note && <small>{guide.note}</small>}
    </div>

    <label className="photo-button">
      <Upload size={18}/>{fileLabel ? 'Choose different file(s)' : 'Choose export file(s)'}
      <input type="file" multiple disabled={busy} accept=".csv,.zip,.json,text/csv,application/zip,application/json" onChange={onFiles}/>
    </label>

    {fileLabel && <small className="import-file-status" role="status">Loaded: {fileLabel}</small>}
    {readError && !preview && <div role="alert" className="error">{readError}</div>}

    {preview && <div className="stack import-preview">
      {preview.children.length > 1 && <div className="import-child-picker">
        <label><span className="import-child-label"><Users size={16}/> Multiple children found in this export</span>
          <select value={selectedChild} disabled={busy} onChange={e => setSelectedChild(e.target.value)}>
            <option value="">Choose which child to import…</option>
            {preview.children.map(name => <option key={name} value={name}>{name}</option>)}
            <option value="__all__">All children (combine into one journal)</option>
          </select>
        </label>
        {preview.needsChildSelection && <small>OpenBabyBuddy tracks one baby per family server. Select a child before importing so records aren’t mixed.</small>}
      </div>}

      <div className="import-summary">
        <div className="import-summary-head" role="status" aria-live="polite">
          <strong>{preview.entries.length} {preview.entries.length === 1 ? 'entry' : 'entries'} ready to import</strong>
          {preview.detectedSources.length > 0 && <small>
            Detected: {preview.detectedSources.map(sourceName).join(', ')}
          </small>}
        </div>
        <div className="import-meta">
          {preview.dateRange && <span>{shortDate(preview.dateRange.start)} – {shortDate(preview.dateRange.end)}</span>}
          {preview.duplicates > 0 && <span>{preview.duplicates} already in journal</span>}
          {preview.issues.length > 0 && <span>{preview.issues.length} couldn’t be imported</span>}
        </div>
        {countList.length > 0 && <ul className="import-counts" aria-label="Entries by category">
          {countList.map(kind => <li key={kind} className={kind}>
            <CareIcon kind={kind} size={16}/>
            <span>{labels[kind]}</span>
            <b>{preview.counts[kind]}</b>
          </li>)}
        </ul>}
      </div>

      {sampleEntries.length > 0 && <div className="import-sample">
        <small>Preview ({sampleEntries.length} newest of {preview.entries.length})</small>
        <div className="entries">
          {sampleEntries.map(item => {
            const fake: Entry = { ...item, author: '', updatedBy: '', version: 1, hasPhoto: false }
            const [title, detail] = summary(fake, units)
            return <div key={item.id} className="entry-row import-row">
              <span className={'symbol ' + item.kind}><CareIcon kind={item.kind} size={18}/></span>
              <span className="entry-copy"><strong>{title}</strong>{detail && <span>{detail}</span>}{item.note && <small>{item.note}</small>}</span>
              <span className="entry-time"><span>{shortDate(item.start)}</span><small>{time(item.start)}</small></span>
            </div>
          })}
        </div>
      </div>}

      {preview.csvHeaders.length > 0 && <details className="help import-mapping" open={mappingOpen} onToggle={e => setMappingOpen(e.currentTarget.open)}>
        <summary><SlidersHorizontal size={16}/> Column mapping</summary>
        <p>Adjust how columns in your CSV map to OpenBabyBuddy fields if your app uses custom header names.{preview.csvFileCount > 1 ? ' Applies to files with matching headers.' : ''}</p>
        <div className="import-map-grid">
          <label>Default activity (if no Type column)
            <select value={effectiveMapping.defaultKind ?? ''} onChange={e => updateMap('defaultKind', e.target.value)}>
              <option value="">Auto-detect per row</option>
              {kinds.map(k => <option key={k} value={k}>{labels[k]}</option>)}
            </select>
          </label>
          {mappingFields.map(([key, label]) => <label key={key}>{label}
            <select value={effectiveMapping[key] ?? ''} onChange={e => updateMap(key, e.target.value)}>
              <option value="">— Auto / none —</option>
              {preview.csvHeaders.map(header => <option key={header} value={header}>{header}</option>)}
            </select>
          </label>)}
        </div>
        {mapping && <button type="button" className="text-button" onClick={() => setMapping(undefined)}>Reset to automatic detection</button>}
      </details>}

      {preview.issues.length > 0 && <details className="help import-issues">
        <summary><AlertCircle size={16}/> {preview.issues.length} row{preview.issues.length === 1 ? '' : 's'} couldn’t be imported</summary>
        <ul>
          {preview.issues.slice(0, 20).map((issue, idx) => <li key={idx}>
            <strong>{issue.file}</strong> · row {issue.row}: {issue.reason}
          </li>)}
          {preview.issues.length > 20 && <li>…and {preview.issues.length - 20} more rows.</li>}
        </ul>
      </details>}

      {preview.entries.length === 0 && preview.duplicates > 0 && !preview.needsChildSelection && <p role="status">Every valid entry in this export is already in your journal.</p>}

      <div className="sheet-actions">
        {activeError && <div role="alert" className="error">{activeError}</div>}
        {status && <small role="status">{status}</small>}
        <button type="button" className="button" disabled={busy || preview.entries.length === 0 || preview.needsChildSelection} onClick={commit}>
          <Check size={18}/>Import {preview.entries.length} {preview.entries.length === 1 ? 'entry' : 'entries'}
        </button>
      </div>
    </div>}
  </div>
}
