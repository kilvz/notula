#!/usr/bin/env python3
"""Helper Marionette untuk mengisi formulir Play Console di Firefox asli
yang berjalan dengan --marionette (port 2828). Dipakai dari skrip lepas
per formulir; setiap fungsi menjalankan JS kecil yang tahan terhadap
perubahan kecil pada DOM aplikasi Console.
"""

import time

from marionette_driver.marionette import Marionette

DEV_ID = "7645682886666229090"
APP_ID = "4974997475450465867"
BASE = (
    "https://play.google.com/console/u/0/developers/{}/app/{}".format(DEV_ID, APP_ID)
)


def connect():
    m = Marionette(host="127.0.0.1", port=2828, read_timeout=120)
    m.start_session()
    return m


def goto(m, path):
    m.navigate(BASE + path)
    time.sleep(8)


def href(m):
    return m.execute_script("return location.href")


def text(m, n=4000):
    return m.execute_script(
        "return document.body ? document.body.innerText.slice(0, %d) : ''" % n
    )


def click_text(m, target, wait=1.8):
    """Klik elemen/label yang teksnya persis target (leaf dulu, lalu leluhur
    yang bisa diklik)."""
    js = """
    const target = %r;
    const els = [...document.querySelectorAll('button,a,[role="button"],label,span,div')];
    const el = els.find(e => (e.innerText || '').trim() === target) ||
               els.find(e => e.children.length === 0 && (e.innerText || '').trim() === target);
    if (!el) return 'not found: ' + target;
    let t = el;
    for (let i = 0; i < 8 && t; i++) {
      if (t.tagName === 'BUTTON' || t.tagName === 'A' || t.tagName === 'LABEL' ||
          t.getAttribute('role') === 'button' || t.getAttribute('role') === 'radio' ||
          t.getAttribute('role') === 'checkbox' || getComputedStyle(t).cursor === 'pointer') {
        t.click(); return 'clicked ' + t.tagName + ': ' + target;
      }
      t = t.parentElement;
    }
    el.click();
    return 'clicked leaf: ' + target;
    """ % target
    r = m.execute_script(js)
    time.sleep(wait)
    return r


def click_button(m, target, wait=2.0):
    js = """
    const target = %r;
    const b = [...document.querySelectorAll('button')].find(e => (e.innerText||'').trim() === target);
    if (!b) return 'button not found: ' + target;
    if (b.disabled) return 'button disabled: ' + target;
    b.click(); return 'clicked button: ' + target;
    """ % target
    r = m.execute_script(js)
    time.sleep(wait)
    return r


def click_in_section(m, title, wait=6):
    """Klik tombol deklarasi pada kartu section berjudul `title`."""
    js = """
    const title = %r;
    const heads = [...document.querySelectorAll('*')]
      .filter(e => e.children.length === 0 && (e.innerText || '').trim() === title);
    if (!heads.length) return 'heading not found';
    let t = heads[0];
    for (let i = 0; i < 25 && t; i++) {
      const btns = [...t.querySelectorAll('button')]
        .filter(b => /declaration|Start|Edit|Manage/i.test(b.innerText || ''));
      if (btns.length === 1) { btns[0].click(); return 'clicked: ' + (btns[0].innerText||'').trim(); }
      t = t.parentElement;
    }
    return 'section button not found';
    """ % title
    r = m.execute_script(js)
    time.sleep(wait)
    return r


def start_declaration(m, index):
    """Klik tombol 'Start declaration' ke-`index` (0-based) di halaman overview."""
    js = """
    const btns = [...document.querySelectorAll('button')]
      .filter(b => (b.innerText || '').trim() === 'Start declaration');
    if (btns.length <= %d) return 'only ' + btns.length + ' buttons';
    btns[%d].click(); return 'clicked start ' + %d;
    """ % (index, index, index)
    r = m.execute_script(js)
    time.sleep(6)
    return r
