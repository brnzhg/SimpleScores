// pdf.js loads its decoders and fonts at run time, from beside the page. Many old scans need them.
import { cpSync } from "node:fs"
for (const dir of ["wasm", "cmaps", "standard_fonts", "iccs"]) {
  cpSync(`node_modules/pdfjs-dist/${dir}`, `public/pdfjs/${dir}`, { recursive: true })
}
