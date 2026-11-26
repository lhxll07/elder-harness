// Load the exact delivered v19. Only its render appearance is changed.
import { boot as bootV19 } from '../../v19/src/fusion-film.js'
import { installStyle } from './style.js'
export async function boot() {
  await bootV19()
  const renderAt = window.__renderAt, setSceneAt = window.__setSceneAt
  const style = installStyle(window.__stage)
  if (window.__renderAt !== renderAt || window.__setSceneAt !== setSceneAt) throw new Error('A style must not replace the v19 animation functions')
  window.__visualStyle = style
  window.__renderAt(0)
}
