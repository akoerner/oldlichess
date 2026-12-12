import h from 'mithril/hyperscript'
import i18n from '../../i18n'
import popupWidget from '../shared/popup'
import router from '../../router'
import redraw from '../../utils/redraw'
import EditorCtrl from './EditorCtrl'
import { MenuInterface } from './menu'

export interface Ctrl extends MenuInterface {
  data: {
    error: string | null
  }
}

export default {

  controller(root: EditorCtrl): Ctrl {
    const data = {
      isOpen: false,
      error: null,
    }

    function open() {
      router.backbutton.stack.push(close)
      data.isOpen = true
      data.error = null
    }

    function close(fromBB?: string) {
      if (fromBB !== 'backbutton' && data.isOpen) router.backbutton.stack.pop()
      data.isOpen = false
    }

    return {
      open: open,
      close: close,
      isOpen() {
        return data.isOpen
      },
      root,
      data,
    }
  },

  view(ctrl: Ctrl): Mithril.Children {
    return popupWidget(
      'pasteFenPopup',
      undefined,
      () => {
        return h('form', {
          onsubmit(e: Event) {
            e.preventDefault()
            const form = e.target as HTMLFormElement
            const input = form.querySelector('textarea') as HTMLTextAreaElement | null
            const value = input ? input.value : ''
            if (value && value.trim().length) {
              const isValid = ctrl.root.loadNewPosition(value)
              if (!isValid) {
                ctrl.data.error = 'Not a valid FEN or PGN'
              } else {
                ctrl.data.error = null
                ctrl.close()
              }
              redraw()
            }
          }
        }, [
          h('textarea', {
            rows: 4,
            placeholder: i18n('pasteTheFenStringHere'),
          }),
          h('div.pastePositionHint', 'A PGN is loaded at the final position of its main line.'),
          ctrl.data.error ? h('div.error', ctrl.data.error) : null,
          h('button[data-icon=E].withIcon.popupAction', i18n('loadPosition'))
        ])
      },
      ctrl.isOpen(),
      ctrl.close
    )
  }
}
