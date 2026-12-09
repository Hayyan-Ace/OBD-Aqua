# Signal catalog format

Signal definitions are data, not code: adding a PID means adding a JSON entry. Bundled catalogs live in `obd/src/main/resources/catalog/` and are loaded by `SignalCatalog.fromResources(...)`. Today only `standard_pids.json` exists; Toyota hybrid entries arrive in M4 (planned as a separate file such as `toyota_hybrid.json`).

## File

```json
{
  "version": 1,
  "signals": [ { ...SignalDefinition... } ]
}
```

Unknown keys are rejected, so typos fail at load time.

## SignalDefinition fields

| Field | Type | Default | Meaning |
| --- | --- | --- | --- |
| `id` | string | required | Stable id, unique across all loaded files; used in Room rows and CSV columns |
| `name` | string | required | Display name |
| `unit` | string | required | Display unit (`°C`, `%`, `rpm`, `V`, `""`) |
| `header` | string | `"7DF"` | 11-bit CAN request header (3 hex digits) |
| `request` | string | required | Hex request, e.g. `010C`, `2181` |
| `offset` | int | `0` | Data byte where `A` starts, counted **after** the positive-reply echo |
| `formula` | string | required | Decode expression (below) |
| `min`, `max` | number | none | Valid range; also checked by tests |
| `tier` | `fast` \| `medium` \| `slow` \| `on_demand` | required | Poll tier |
| `verified` | bool | required | `false` until a car log confirms the decode. Layer 2 ignores unverified signals. |
| `engineRunningOnly` | bool | `false` | Only meaningful with RPM > 0; never baselined with the engine stopped |
| `source` | string | none | Where the definition came from |
| `notes` | string | none | Free text |

### The positive-reply echo

A positive reply starts with the service + 0x40 followed by the rest of the request: `010C` → `41 0C`, `2181` → `61 81`, `03` → `43`. `SignalCatalog.decode` checks the echo, skips it, then applies `offset`. Toyota sources disagree on whether their offsets include the `61 xx` header, so check each against a raw log (M4).

Several signals can share one request (e.g. `mil_on` and `dtc_count` both come from `0101`). `SignalCatalog.byRequest()` groups them so one reply feeds all of them.

## Formula language

| Element | Meaning |
| --- | --- |
| `A` … `Z` | Unsigned data bytes from `offset` (A = first) |
| numbers | Decimal literals, e.g. `100`, `0.1` |
| `+ - * /`, unary `-`, `( )` | Arithmetic with usual precedence |
| `bits(x, start, count)` | Unsigned bit field, start 0 = least significant bit |
| `bit(x, n)` | Same as `bits(x, n, 1)` |
| `s8(x)` | Signed byte |
| `s16(hi, lo)` | Signed 16-bit from two bytes |

Unsigned 16-bit is `(A*256+B)`. Formulas are parsed when the catalog loads; a parse error, a non-hex request or header, or a duplicate id fails loudly. `Formula.bytesNeeded` (highest letter used) guards against short replies; `decode` returns `null` instead of throwing.

### Examples

| Signal | Request | Formula |
| --- | --- | --- |
| Engine RPM | `010C` | `(A*256+B)/4` |
| Coolant | `0105` | `A-40` |
| Fuel trim | `0106` | `(A-128)*100/128` |
| MIL on | `0101` | `bit(A, 7)` |
| DTC count | `0101` | `bits(A, 0, 7)` |
| HV current (M4 candidate) | `2198` @ 7E2 | `(A*256+B-32768)/100` |

## Tests

`SignalCatalogTest` loads the bundled catalog, decodes known replies for every standard signal, and checks that full-scale inputs stay within `min`/`max`. Add a known-reply case for every new signal.
