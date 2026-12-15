import type { ReactNode } from 'react'

interface Props {
  title: string
  children?: ReactNode
}

/** Page with a title and a pending-content notice, until the story that implements the screen. */
export function PlaceholderPage({ title, children }: Props) {
  return (
    <section>
      <h1>{title}</h1>
      {children}
      <p className="notice">Tela em construção.</p>
    </section>
  )
}
