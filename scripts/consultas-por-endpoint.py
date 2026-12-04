#!/usr/bin/env python3
"""Junta la medición de consultas por endpoint (informe del 2026-12-03).

La medición la escribe `src/test/java/com/renaser/os/medicion/ConsultasPorEndpoint.java` cuando la suite de integración
corre con `-Dconsultas.medir=true`: una línea JSON por petición HTTP, más los mappings de los controladores y lo que
corrió fuera de una petición. Este script lo agrega por endpoint (método + patrón):

    python3 scripts/consultas-por-endpoint.py [--md docs/historial/...md] target/consultas-por-peticion.jsonl [otro.jsonl ...]

Escribe `target/consultas-por-endpoint.json` y, con `--md`, el informe en Markdown. Varios .jsonl (p. ej. las partes
integracion-a y integracion-b) se suman. Solo usa la biblioteca estándar.

El TOPE por endpoint (Ola 0 del plan de escala) usa el mismo registro:

    python3 scripts/consultas-por-endpoint.py --verificar src/test/resources/topes-de-consultas.json target/consultas-por-peticion.jsonl
    python3 scripts/consultas-por-endpoint.py --generar-topes src/test/resources/topes-de-consultas.json parte-a.jsonl parte-b.jsonl

`--verificar` sale con 1 si un endpoint pasó su tope de sentencias por petición, si un endpoint medido no tiene tope o
si una petición repitió la misma sentencia normalizada más veces de las permitidas (`repetidaMaxima`, o la cifra de su
excepción). Solo juzga los endpoints que aparecen en el registro: el CI corre la integración en dos partes y cada una
verifica lo suyo. `--generar-topes` arma el archivo desde una medición (la conserva lo que ya tenga motivo).
"""
import argparse
import json
import statistics
import sys
from collections import Counter, defaultdict
from datetime import date

UMBRAL_REPETIDA = 3          # misma sentencia normalizada en UNA petición
CRECE_MIN_DIFERENCIA = 10    # entre llamadas exitosas del mismo endpoint


def leer(archivos):
    peticiones, mappings, asincronas, fuera = [], {}, Counter(), Counter()
    for archivo in archivos:
        with open(archivo, encoding="utf-8") as f:
            for linea in f:
                linea = linea.strip()
                if not linea:
                    continue
                r = json.loads(linea)
                t = r["tipo"]
                if t == "peticion":
                    peticiones.append(r)
                elif t == "mapping":
                    mappings[(r["metodo"], r["patron"])] = r["controlador"]
                elif t == "asincrona":
                    asincronas[(r["metodo"], r["patron"])] += r["sentencias"]
                elif t == "fuera":
                    fuera[r["hilo"]] += r["sentencias"]
    return peticiones, mappings, asincronas, fuera


def resumen(valores):
    if not valores:
        return None
    return {"min": min(valores), "mediana": statistics.median(valores), "max": max(valores)}


def agregar(peticiones, mappings, asincronas):
    grupos = defaultdict(list)
    for p in peticiones:
        grupos[(p["metodo"], p["patron"])].append(p)
    endpoints = []
    for (metodo, patron), ps in grupos.items():
        exitosas = [p for p in ps if 200 <= p["estado"] < 400 and p["llegoAlControlador"]]
        base = exitosas or ps
        repetidas = {}
        for p in ps:
            for r in p["repetidas"]:
                if r["veces"] >= UMBRAL_REPETIDA and r["veces"] > repetidas.get(r["sql"], (0, ""))[0]:
                    repetidas[r["sql"]] = (r["veces"], p["clase"])
        totales_ok = [p["total"] for p in exitosas]
        crece = None
        if len(exitosas) >= 2:
            mayor = max(exitosas, key=lambda p: p["total"])
            menor = min(exitosas, key=lambda p: p["total"])
            # Crece «con los datos» si la llamada más cara repite sentencias (menos distintas que totales) y la
            # diferencia con la más barata es grande; si solo crece el número de distintas, es otro camino del código.
            if mayor["total"] - menor["total"] >= CRECE_MIN_DIFERENCIA and mayor["total"] - mayor["distintas"] >= CRECE_MIN_DIFERENCIA // 2:
                crece = {"min": menor["total"], "max": mayor["total"], "distintasEnLaMax": mayor["distintas"],
                         "clase": mayor["clase"]}
        n = len(base)
        endpoints.append({
            "metodo": metodo,
            "patron": patron,
            "controlador": mappings.get((metodo, patron)) or mappings.get(("*", patron)),
            "llamadas": len(ps),
            "exitosas": len(exitosas),
            "estados": dict(sorted(Counter(str(p["estado"]) for p in ps).items())),
            "rechazadasAntesDelControlador": sum(1 for p in ps if not p["llegoAlControlador"]),
            "sentencias": resumen([p["total"] for p in base]),
            "sentenciasTodas": resumen([p["total"] for p in ps]),
            "promedioPorTipo": {k: round(sum(p[k] for p in base) / n, 1) for k in ("select", "insert", "update", "delete", "otra")},
            "lotes": sum(p["lotes"] for p in base),
            "tablas": sorted({t for p in ps for t in p["tablas"]}),
            "msMediana": statistics.median(p["ms"] for p in base),
            "posibleNmas1": bool(repetidas) or crece is not None,
            "repetidas": [{"veces": v, "clase": c, "sql": s} for s, (v, c) in sorted(repetidas.items(), key=lambda x: -x[1][0])][:5],
            "creceConLosDatos": crece,
            "asincronas": asincronas.get((metodo, patron), 0),
            "clases": sorted({p["clase"] for p in ps}),
            "base": "exitosas" if exitosas else "todas (ninguna exitosa)",
        })
    endpoints.sort(key=lambda e: (-e["sentencias"]["max"], -e["sentencias"]["mediana"], e["patron"]))
    return endpoints


def no_cubiertos(mappings, endpoints):
    vistos = {(e["metodo"], e["patron"]) for e in endpoints}
    patrones_vistos = {e["patron"] for e in endpoints}
    faltan = []
    for (metodo, patron), controlador in sorted(mappings.items(), key=lambda x: (x[0][1], x[0][0])):
        if metodo == "*" and patron in patrones_vistos:
            continue
        if (metodo, patron) not in vistos:
            faltan.append({"metodo": metodo, "patron": patron, "controlador": controlador})
    return faltan


def fmt(x):
    return f"{x:g}" if isinstance(x, (int, float)) else str(x)


def md(datos):
    eps = [e for e in datos["endpoints"] if not e["patron"].startswith("(sin patrón)")]
    sin = [e for e in datos["endpoints"] if e["patron"].startswith("(sin patrón)")]
    l = []
    a = l.append
    a(f"# Consultas a la base por endpoint — medición del {datos['fecha']}")
    a("")
    a("Medición **dinámica**: cuántas sentencias SQL llegan a la base en cada petición HTTP que hace la suite de integración "
      "(`*IT.java`, Testcontainers con Postgres real). La complementa el análisis estático del código, que se hizo aparte.")
    a("")
    if datos.get("nota"):
        a("> **Atención.** " + datos["nota"])
        a("")
    a("## Cómo se midió")
    a("")
    a("- `ConsultasPorEndpoint` (solo en `src/test`, apagado por defecto) envuelve el `DataSource` a nivel JDBC: cuenta JPA/Hibernate, "
      "`JdbcClient` y `JdbcTemplate` por igual. Cada `execute*` es una sentencia; un `executeBatch` cuenta como **una** (un viaje a la base).")
    a("- Un filtro de servlet, primero en la cadena (antes de Spring Security), asocia las sentencias del hilo con la petición y guarda "
      "método, **patrón** del mapping, estado HTTP y lo contado. Por eso las cifras **incluyen** lo que cuesta la sesión y los permisos.")
    a("- Las peticiones que Security corta (401/403) no llegan al controlador; su patrón se resuelve con el mismo mapping y se cuentan aparte.")
    a("- Las cifras de cada endpoint se toman de sus llamadas **exitosas** (2xx/3xx que llegaron al controlador); si no tuvo ninguna, de todas.")
    a(f"- **Posible N+1**: la misma sentencia (normalizada: sin literales y con las listas `IN` colapsadas) se repite ≥ {UMBRAL_REPETIDA} veces "
      f"en una sola petición, o la llamada exitosa más cara supera a la más barata en ≥ {CRECE_MIN_DIFERENCIA} sentencias repitiendo SQL.")
    a("- Lo que corre en un hilo virtual lanzado por la petición (`@Async`, cuerpo de un streaming) va en la columna «asínc.»; "
      "lo de otros hilos (tareas programadas, preparación de datos de la prueba, Flyway) no se atribuye a ningún endpoint.")
    a("- Reproducir: `pesado.sh ./mvnw -B -ntp verify -Dtest=NingunaPruebaUnitaria -Dsurefire.failIfNoSpecifiedTests=false "
      "-Dconsultas.medir=true -Djacoco.skip=true` y `python3 scripts/consultas-por-endpoint.py --md <este archivo> target/consultas-por-peticion.jsonl`.")
    a("")
    a("**Límite importante**: los datos son los que arma cada prueba (pocos registros). Un endpoint que en la medición cuesta poco puede "
      "crecer en producción con más filas; por eso la bandera de N+1 por repetición importa más que el número absoluto.")
    a("")
    t = datos["totales"]
    a("## Resumen")
    a("")
    a(f"- Peticiones medidas: **{t['peticiones']}** ({t['peticionesSinPatron']} sin patrón de controlador).")
    a(f"- Endpoints medidos: **{t['endpointsMedidos']}** de **{t['mappings']}** mappings de `src/main`; sin cubrir por ninguna IT: **{t['noCubiertos']}**.")
    a(f"- Endpoints con posible N+1: **{t['posibleNmas1']}**.")
    a(f"- Sentencias fuera de una petición (no atribuibles): {t['fuera']}; asíncronas atribuidas a un endpoint: {t['asincronas']}.")
    a("")
    a("## Top 30 más caros")
    a("")
    a("| # | Método | Patrón | Llamadas | Mín | Mediana | Máx | SELECT/INSERT/UPDATE/DELETE (prom.) | N+1 |")
    a("|---|---|---|---|---|---|---|---|---|")
    for i, e in enumerate(eps[:30], 1):
        s, p = e["sentencias"], e["promedioPorTipo"]
        a(f"| {i} | {e['metodo']} | `{e['patron']}` | {e['llamadas']} | {fmt(s['min'])} | {fmt(s['mediana'])} | {fmt(s['max'])} | "
          f"{p['select']:g}/{p['insert']:g}/{p['update']:g}/{p['delete']:g} | {'sí' if e['posibleNmas1'] else ''} |")
    a("")
    a("## Sospechas de N+1")
    a("")
    sospechas = [e for e in eps if e["posibleNmas1"]]
    if not sospechas:
        a("Ninguna con los umbrales usados.")
    for e in sorted(sospechas, key=lambda e: -max([r["veces"] for r in e["repetidas"]] or [0])):
        a(f"### {e['metodo']} `{e['patron']}`")
        a("")
        a(f"Controlador: `{e['controlador']}` · sentencias mín/mediana/máx: {fmt(e['sentencias']['min'])}/"
          f"{fmt(e['sentencias']['mediana'])}/{fmt(e['sentencias']['max'])} · IT: {', '.join(e['clases'][:4])}")
        a("")
        if e["creceConLosDatos"]:
            c = e["creceConLosDatos"]
            a(f"- Crece entre llamadas: de {c['min']} a {c['max']} sentencias (la más cara con {c['distintasEnLaMax']} distintas, en `{c['clase']}`).")
        for r in e["repetidas"][:3]:
            sql = r["sql"] if len(r["sql"]) <= 400 else r["sql"][:400] + "…"
            a(f"- **{r['veces']} veces** en una petición (`{r['clase']}`):")
            a("")
            a("  ```sql")
            a(f"  {sql}")
            a("  ```")
        a("")
    a("## Tabla completa por endpoint")
    a("")
    a("Ordenada de más a menos sentencias (máximo, luego mediana). «Rech.» = peticiones cortadas antes del controlador.")
    a("")
    a("| Método | Patrón | Llam. | Rech. | Estados | Mín | Med. | Máx | S/I/U/D prom. | Asínc. | ms med. | N+1 | Tablas |")
    a("|---|---|---|---|---|---|---|---|---|---|---|---|---|")
    for e in eps:
        s, p = e["sentencias"], e["promedioPorTipo"]
        estados = " ".join(f"{k}×{v}" for k, v in e["estados"].items())
        tablas = ", ".join(x.replace("renaser.", "") for x in e["tablas"][:8]) + (" …" if len(e["tablas"]) > 8 else "")
        a(f"| {e['metodo']} | `{e['patron']}` | {e['llamadas']} | {e['rechazadasAntesDelControlador']} | {estados} | {fmt(s['min'])} | "
          f"{fmt(s['mediana'])} | {fmt(s['max'])} | {p['select']:g}/{p['insert']:g}/{p['update']:g}/{p['delete']:g} | {e['asincronas']} | "
          f"{fmt(e['msMediana'])} | {'sí' if e['posibleNmas1'] else ''} | {tablas} |")
    a("")
    if sin:
        a("## Peticiones sin patrón de controlador")
        a("")
        a("Rutas que ningún controlador atiende (404, recursos estáticos, actuator, WebSocket). La ruta va con los ids enmascarados.")
        a("")
        a("| Método | Ruta | Llamadas | Estados | Máx. sentencias |")
        a("|---|---|---|---|---|")
        for e in sin:
            a(f"| {e['metodo']} | `{e['patron'].replace('(sin patrón) ', '')}` | {e['llamadas']} | "
              f"{' '.join(f'{k}×{v}' for k, v in e['estados'].items())} | {fmt(e['sentenciasTodas']['max'])} |")
        a("")
    a(f"## Endpoints que ninguna IT llamó ({len(datos['noCubiertos'])})")
    a("")
    a("No tienen cifra medida: para ellos vale solo el análisis estático.")
    a("")
    a("| Método | Patrón | Controlador |")
    a("|---|---|---|")
    for n in datos["noCubiertos"]:
        a(f"| {n['metodo']} | `{n['patron']}` | `{n['controlador']}` |")
    a("")
    a("## Sentencias fuera de una petición")
    a("")
    a("No se atribuyen a ningún endpoint. Son sobre todo la preparación de datos de las pruebas (hilo `main`) y Flyway.")
    a("")
    a("| Hilo | Sentencias |")
    a("|---|---|")
    for h, n in sorted(datos["fuera"].items(), key=lambda x: -x[1]):
        a(f"| `{h}` | {n} |")
    a("")
    return "\n".join(l)


# ---------------------------------------------------------------- topes por endpoint (Ola 0)

REPETIDA_MAXIMA = 2   # misma sentencia normalizada en una petición: 3 o más veces es un N+1 (la Java la anota desde 3)
# Margen del tope sobre lo medido (D-371): la misma IT hace ±1 sentencia según el orden de las pruebas y lo que ya esté en
# caché (p. ej. GET /soporte-ti/funcionalidades hizo 4 en una corrida del CI y 5 en otra con el mismo código). Sin margen
# el CI queda inestable para todos los PR. Tope = medido + máx(MARGEN_MINIMO, ⌈MARGEN_PORCENTAJE % de lo medido⌉).
# La regla base de repetición (más de REPETIDA_MAXIMA veces = N+1) no lleva margen. Las EXCEPCIONES (N+1 que ya existen)
# sí: su cifra crece con los datos que arma la IT (GET /admin/caja repitió 125 veces en una corrida y 126 en otra).
MARGEN_MINIMO = 1
MARGEN_PORCENTAJE = 10


def tope_con_margen(medido, minimo=MARGEN_MINIMO, porcentaje=MARGEN_PORCENTAJE):
    return medido + max(minimo, -(-medido * porcentaje // 100))
COMO_SE_ARREGLA = ("Cómo se arregla: lee en lote en vez de una consulta por elemento (una consulta con `IN (:ids)` o `= ANY(:ids)` "
                   "que devuelve un Map, como `LoadAsignacionesPort.porCelulas` o `ParticipacionProgramaFinder.deParticipantes`), "
                   "o trae lo que falta con un JOIN. Si el costo nuevo es legítimo, sube el tope en "
                   "src/test/resources/topes-de-consultas.json CON un \"motivo\" (scripts/reglas-de-codigo.test.mjs lo exige).")


def clave(metodo, patron):
    return f"{metodo} {patron}"


def medido_por_endpoint(peticiones):
    """Por endpoint: la petición más cara y la sentencia más repetida en una sola petición (con la IT de donde vino)."""
    out = {}
    for p in peticiones:
        if p["patron"].startswith("(sin patrón)"):
            continue  # 404, estáticos, actuator: ningún controlador
        e = out.setdefault(clave(p["metodo"], p["patron"]),
                           {"maximo": -1, "claseMax": None, "estadoMax": None, "veces": 0, "sql": None, "claseVeces": None, "llamadas": 0})
        e["llamadas"] += 1
        if p["total"] > e["maximo"]:
            e.update(maximo=p["total"], claseMax=p["clase"], estadoMax=p["estado"])
        for r in p["repetidas"]:
            if r["veces"] > e["veces"]:
                e.update(veces=r["veces"], sql=r["sql"], claseVeces=p["clase"])
    return out


def leer_topes(ruta):
    with open(ruta, encoding="utf-8") as f:
        return json.load(f)


def verificar(ruta_topes, archivos):
    peticiones, _, _, _ = leer(archivos)
    if not peticiones:
        print("✘ No hay peticiones medidas en " + ", ".join(archivos) + ": ¿corrieron las IT con -Dconsultas.medir=true?")
        return 1
    datos = leer_topes(ruta_topes)
    topes = datos["topes"]
    excepciones = datos.get("excepcionesDeRepeticion", {})
    repetida_maxima = datos.get("repetidaMaxima", REPETIDA_MAXIMA)
    margen = datos.get("margen", {})
    con_margen = lambda n: tope_con_margen(n, margen.get("minimo", MARGEN_MINIMO), margen.get("porcentaje", MARGEN_PORCENTAJE))
    medido = medido_por_endpoint(peticiones)
    errores, bajables = [], []
    for k, m in sorted(medido.items()):
        tope = topes.get(k)
        if tope is None:
            errores.append(f"{k}: no tiene tope y en esta corrida hizo hasta {m['maximo']} sentencias en una petición (IT {m['claseMax']}). "
                           f"Agrégalo a {ruta_topes} → \"topes\": \"{k}\": {{\"maximo\": {m['maximo']}}} "
                           f"(o regenera con --generar-topes y revisa el diff).")
        elif m["maximo"] > tope["maximo"]:
            errores.append(f"{k}: hizo {m['maximo']} sentencias en una petición (IT {m['claseMax']}, estado {m['estadoMax']}) y su tope "
                           f"es {tope['maximo']}. Busca qué consulta nueva se sumó (la medición está en el .jsonl, línea de esa IT). "
                           + COMO_SE_ARREGLA)
        elif con_margen(m["maximo"]) < tope["maximo"]:
            bajables.append(f"{k}: tope {tope['maximo']}, medido {m['maximo']} (con el margen, {con_margen(m['maximo'])})")
        permitida = excepciones.get(k, {}).get("veces", repetida_maxima)
        if m["veces"] > permitida:
            donde = "su excepción permite" if k in excepciones else "lo permitido es"
            errores.append(f"{k}: una petición repitió {m['veces']} veces la misma sentencia (IT {m['claseVeces']}) y {donde} {permitida}. "
                           f"Es un N+1. La sentencia: {m['sql'][:300]}. " + COMO_SE_ARREGLA)
        elif k in excepciones and con_margen(m["veces"]) < excepciones[k]["veces"]:
            bajables.append(f"{k}: excepción de repetición {excepciones[k]['veces']}, medido {max(m['veces'], 0)}"
                            + (" (ya no repite: bórrala)" if m["veces"] <= repetida_maxima else ""))
    print(f"Topes de consultas: {len(medido)} endpoints medidos en esta corrida, {len(topes)} topes y "
          f"{len(excepciones)} excepciones de repetición en {ruta_topes}.")
    if bajables:
        print(f"Se pueden bajar ({len(bajables)}; bájalos en el PR que arregla el endpoint, el trinquete solo deja bajar):")
        for b in bajables[:40]:
            print("  · " + b)
    if errores:
        print(f"\n✘ {len(errores)} endpoint(s) pasaron su tope de consultas:")
        for e in errores:
            print("  ✘ " + e)
        return 1
    print("✔ Ningún endpoint pasó su tope ni repitió una sentencia más de lo permitido.")
    return 0


def generar_topes(ruta_topes, archivos):
    """Arma el archivo desde la medición: tope = lo más caro medido + el margen; excepción = la repetición más alta si pasa de 2.

    Con varias corridas (la completa, las partes del CI) se toma el máximo de todas: un endpoint queda con la cifra de su
    corrida más cara.
    """
    peticiones, _, _, _ = leer(archivos)
    medido = medido_por_endpoint(peticiones)
    previo = {}
    try:
        previo = leer_topes(ruta_topes)
    except FileNotFoundError:
        pass
    topes, excepciones = {}, {}
    for k, m in sorted(medido.items()):
        anterior = previo.get("topes", {}).get(k, {})
        nuevo = tope_con_margen(m["maximo"])
        topes[k] = {"maximo": max(nuevo, anterior.get("maximo", 0)) if anterior.get("motivo") else nuevo, "medido": m["maximo"]}
        if anterior.get("motivo"):
            topes[k]["motivo"] = anterior["motivo"]
        if m["veces"] > REPETIDA_MAXIMA:
            excepciones[k] = {"veces": tope_con_margen(m["veces"]), "medido": m["veces"], "clase": m["claseVeces"]}
            if previo.get("excepcionesDeRepeticion", {}).get(k, {}).get("motivo"):
                excepciones[k]["motivo"] = previo["excepcionesDeRepeticion"][k]["motivo"]
    for k, t in previo.get("topes", {}).items():
        topes.setdefault(k, t)  # un endpoint que esta corrida no midió conserva su tope
    for k, e in previo.get("excepcionesDeRepeticion", {}).items():
        if k not in medido:
            excepciones.setdefault(k, e)
    datos = {
        "$leeme": previo.get("$leeme", LEEME),
        "repetidaMaxima": previo.get("repetidaMaxima", REPETIDA_MAXIMA),
        "margen": {"minimo": MARGEN_MINIMO, "porcentaje": MARGEN_PORCENTAJE},
        "topes": dict(sorted(topes.items())),
        "excepcionesDeRepeticion": dict(sorted(excepciones.items())),
    }
    with open(ruta_topes, "w", encoding="utf-8") as f:
        f.write(json_una_linea_por_endpoint(datos))
    print(f"{len(topes)} topes y {len(excepciones)} excepciones de repetición en {ruta_topes}.")
    return 0


def json_una_linea_por_endpoint(datos):
    """JSON válido con un endpoint por línea: el diff de un PR que baja o sube un tope se lee de un vistazo."""
    j = lambda x: json.dumps(x, ensure_ascii=False)
    partes = ["{", ' "$leeme": [', ",\n".join("  " + j(x) for x in datos["$leeme"]), " ],",
              f' "repetidaMaxima": {datos["repetidaMaxima"]},', f' "margen": {j(datos["margen"])},']
    for nombre, ultimo in (("topes", False), ("excepcionesDeRepeticion", True)):
        filas = [f"  {j(k)}: {j(v)}" for k, v in datos[nombre].items()]
        partes += [f" {j(nombre)}: {{", ",\n".join(filas), " }" + ("" if ultimo else ",")]
    return "\n".join(p for p in partes if p) + "\n}\n"


LEEME = [
    "Tope de sentencias SQL por petición de cada endpoint (Ola 0 del plan de escala, PR #200). Lo verifica el CI:",
    "scripts/verificar.sh corre las IT con -Dconsultas.medir=true y después scripts/consultas-por-endpoint.py --verificar.",
    "topes[\"MÉTODO patrón\"].medido: lo más caro medido en una petición (todas las llamadas de las IT, cualquier estado),",
    "el máximo entre todas las corridas usadas (la completa del 2026-12-03, la local de la rama y las partes del CI).",
    "topes[...].maximo: el tope que se verifica = medido + máx(margen.minimo, ⌈margen.porcentaje % de medido⌉), porque la",
    "misma IT hace ±1 sentencia según el orden de las pruebas y la caché. Al arreglar un endpoint, baja medido y maximo.",
    "repetidaMaxima: cuántas veces puede repetirse la MISMA sentencia normalizada en una petición; más es un N+1 (sin margen).",
    "excepcionesDeRepeticion: los N+1 que ya existían el 2026-12-03. medido = cuántas veces se repitió la sentencia; veces =",
    "lo permitido, con el mismo margen (la cifra crece con los datos de la IT). Solo se achica.",
    "Trinquete (scripts/reglas-de-codigo.test.mjs): bajar un tope o borrar una excepción es libre; subir un tope, sumar o",
    "subir una excepción exige un campo \"motivo\" nuevo (qué cambió y por qué es legítimo, con su D-NN o issue).",
]


def main():
    if len(sys.argv) > 2 and sys.argv[1] in ("--verificar", "--generar-topes"):
        modo, ruta, archivos = sys.argv[1], sys.argv[2], sys.argv[3:]
        if not archivos:
            sys.exit(f"Uso: {sys.argv[0]} {modo} <topes.json> <registro.jsonl> [otro.jsonl ...]")
        sys.exit(verificar(ruta, archivos) if modo == "--verificar" else generar_topes(ruta, archivos))
    ap = argparse.ArgumentParser()
    ap.add_argument("archivos", nargs="+")
    ap.add_argument("--json", default="target/consultas-por-endpoint.json")
    ap.add_argument("--md")
    ap.add_argument("--fecha", default=date.today().isoformat())
    ap.add_argument("--nota", help="aviso que va arriba del informe (p. ej. si la corrida quedó parcial)")
    args = ap.parse_args()
    peticiones, mappings, asincronas, fuera = leer(args.archivos)
    if not peticiones:
        sys.exit("No hay peticiones medidas: ¿corrió la suite con -Dconsultas.medir=true?")
    endpoints = agregar(peticiones, mappings, asincronas)
    faltan = no_cubiertos(mappings, endpoints)
    medidos = [e for e in endpoints if not e["patron"].startswith("(sin patrón)")]
    datos = {
        "fecha": args.fecha,
        "nota": args.nota,
        "totales": {
            "peticiones": len(peticiones),
            "peticionesSinPatron": sum(1 for p in peticiones if p["patron"].startswith("(sin patrón)")),
            "endpointsMedidos": len(medidos),
            "mappings": len(mappings),
            "noCubiertos": len(faltan),
            "posibleNmas1": sum(1 for e in medidos if e["posibleNmas1"]),
            "fuera": sum(fuera.values()),
            "asincronas": sum(asincronas.values()),
        },
        "endpoints": endpoints,
        "noCubiertos": faltan,
        "fuera": dict(fuera),
    }
    with open(args.json, "w", encoding="utf-8") as f:
        json.dump(datos, f, ensure_ascii=False, indent=1)
    if args.md:
        with open(args.md, "w", encoding="utf-8") as f:
            f.write(md(datos))
    print(json.dumps(datos["totales"], ensure_ascii=False))


if __name__ == "__main__":
    main()
