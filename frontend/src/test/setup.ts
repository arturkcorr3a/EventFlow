import '@testing-library/jest-dom/vitest'
import { cleanup } from '@testing-library/react'
import { afterEach } from 'vitest'
import { telemetria } from '../api/telemetria'

afterEach(() => {
  telemetria.reset()
  cleanup()
})
