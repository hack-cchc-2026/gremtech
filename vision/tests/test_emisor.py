"""Cuándo se emite un evento: sin repetir lo mismo por cambios que no son una situación nueva."""

import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(__file__), ".."))

import evento  # noqa: E402


def ev(personas, zona="Z-B"):
    return evento.construir(fuente="webcam", zona=zona, fps=9.5, personas=personas, peligros=[], ts="2026-12-19T20:00:00.000-03:00")


def persona(track, casco=False, trabajador=None):
    return {"track": track, "trabajador": trabajador, "consentimiento": False, "casco": casco, "chaleco": False}


class FirmaTest(unittest.TestCase):
    def test_cambio_de_track_u_orden_no_es_un_cambio(self):
        a = ev([persona(1), persona(2, casco=True)])
        b = ev([persona(7, casco=True), persona(9)])
        self.assertEqual(evento.firma(a), evento.firma(b))

    def test_cambio_de_epp_o_de_zona_si_es_un_cambio(self):
        self.assertNotEqual(evento.firma(ev([persona(1)])), evento.firma(ev([persona(1, casco=True)])))
        self.assertNotEqual(evento.firma(ev([persona(1)])), evento.firma(ev([persona(1)], zona="Z-A")))


class EmisorTest(unittest.TestCase):
    def test_lo_mismo_se_repite_solo_cada_intervalo(self):
        e = evento.Emisor()
        e._escribir = lambda evento_: None
        self.assertTrue(e.quizas_emitir(ev([persona(1)]), t=100.0))
        # Mismo contenido con otro track: no sale hasta que pase el intervalo.
        self.assertFalse(e.quizas_emitir(ev([persona(5)]), t=101.5))
        self.assertFalse(e.quizas_emitir(ev([persona(6)]), t=100.0 + evento.INTERVALO_S - 0.1))
        self.assertTrue(e.quizas_emitir(ev([persona(6)]), t=100.0 + evento.INTERVALO_S))

    def test_un_cambio_real_sale_pero_no_mas_de_uno_por_segundo(self):
        e = evento.Emisor()
        e._escribir = lambda evento_: None
        self.assertTrue(e.quizas_emitir(ev([persona(1)]), t=10.0))
        self.assertFalse(e.quizas_emitir(ev([persona(1, casco=True)]), t=10.5))
        self.assertTrue(e.quizas_emitir(ev([persona(1, casco=True)]), t=10.0 + evento.MIN_ENTRE_CAMBIOS_S))


if __name__ == "__main__":
    unittest.main()
