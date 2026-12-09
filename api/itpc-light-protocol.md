# ITPC200 JMTXML Light Protocol

Controls the Robot L100 traffic lights on an ITPC200. ITPC200 light firmware
1.4 and later.

## CDC port

The lights are a USB CDC serial port on the ITPC200:

```
/dev/serial/by-id/usb-RadicalES_ITPC200_<serial>-if05
```

Use this name, not `/dev/ttyACMn`, whose number can change. Baud rate, parity
and stop bits make no difference. Open the port in raw mode (no echo, no line
translation), from one program at a time.

When the port is opened, and whenever its DTR/RTS lines change, the ITPC200
sends a banner line:

```
<ITPC200 device="Lights" version="1.5" />
```

`version` is the firmware version. The banner can arrive more than once. Skip it
when reading replies.

## DisplayMessage

```xml
<DisplayMessage PID="601" Id="0" Red="True" Green="False" Yellow="False" />
```

| Attribute | Required | Values | Meaning |
| --- | --- | --- | --- |
| `PID` | yes | `601` | Product id of the L100 light. |
| `Id` | yes | `0` or `1` | Which light. |
| `Red` | no | `True` / `False` | Red lamp. |
| `Yellow` | no | `True` / `False` | Yellow lamp. |
| `Green` | no | `True` / `False` | Green lamp. |

- Every command sets all three colours. A colour left out is switched **off**,
  so `<DisplayMessage PID="601" Id="0" />` turns light 0 off.
- `True` / `False` are not case-sensitive. Element and attribute names are.
- Attributes may be in any order, quoted with `"` or `'`.
- Any other attribute is rejected.
- The lights stay as set until the next command.

## Replies

Every command gets exactly one reply line, terminated with CRLF.

Success, with the state now on the light:

```xml
<DisplayMessage PID="601" Id="0" Red="True" Green="False" Yellow="False" Result="OK"/>
```

Failure:

```xml
<DisplayMessage Result="Error" Reason="bad-id"/>
```

| `Reason` | Cause |
| --- | --- |
| `parse` | Malformed element: bad quoting, a missing `=`, more than 8 attributes, longer than 159 characters, or a closing tag. |
| `unknown-command` | Element name is not `DisplayMessage`. |
| `bad-attribute` | Unknown attribute, or a colour that is not `True`/`False`. |
| `bad-pid` | `PID` missing or not `601`. |
| `bad-id` | `Id` missing or not `0`/`1`. |
| `i2c` | The light did not respond. `Detail="nak"`: no light with that `Id`. `Detail="timeout"`: the connection to the lights is stuck. |

```xml
<DisplayMessage Result="Error" Reason="i2c" Detail="nak"/>
```

After an error the light keeps its previous state.

## Framing

- One command is everything from `<` to the next `>`. Text between commands is
  ignored, so a command may end with `\n`, `\r\n` or nothing.
- Attribute values cannot contain `>`.
- `<?xml ...?>` and `<!-- ... -->` are skipped, with no reply.
- Replies come in the order the commands were sent. Wait for each reply before
  sending the next command (a timeout of 1 second is plenty).

## Example

```
→ <DisplayMessage PID="601" Id="0" Green="True" />
← <DisplayMessage PID="601" Id="0" Red="False" Green="True" Yellow="False" Result="OK"/>
→ <DisplayMessage PID="601" Id="0" Red="True" Yellow="True" />
← <DisplayMessage PID="601" Id="0" Red="True" Green="False" Yellow="True" Result="OK"/>
→ <DisplayMessage PID="601" Id="1" Red="True" />
← <DisplayMessage Result="Error" Reason="i2c" Detail="nak"/>
→ <DisplayMessage PID="601" Id="0" Blue="True" />
← <DisplayMessage Result="Error" Reason="bad-attribute"/>
→ <DisplayMessage PID="601" Id="0" />
← <DisplayMessage PID="601" Id="0" Red="False" Green="False" Yellow="False" Result="OK"/>
```
