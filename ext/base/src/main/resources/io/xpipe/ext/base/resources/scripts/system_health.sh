# This script is sourced into the user's shell, so it has to be POSIX compliant and must not leave any variables behind
_xpipe_delimiter="-------------------------------------"

printf 'Hostname : %s\n' "$(hostname -f 2>/dev/null || hostname -s 2>/dev/null || uname -n)"
printf 'Kernel Version : %s\n' "$(uname -r)"
printf 'OS Architecture : %s\n' "$(uname -m)"
printf 'System Uptime : %s\n' "$(uptime -p 2>/dev/null || uptime 2>/dev/null)"
printf 'Current System Date & Time : %s\n' "$(date +%c)"

if [ -r /proc/meminfo ]; then
    printf 'Total Swap Memory in MiB : %s, in GiB : %s\n' \
        "$(awk '/^SwapTotal:/ {print $2/1024}' /proc/meminfo)" \
        "$(awk '/^SwapTotal:/ {print $2/1024/1024}' /proc/meminfo)"
    printf 'Swap Free Memory in MiB : %s, in GiB : %s\n' \
        "$(awk '/^SwapFree:/ {print $2/1024}' /proc/meminfo)" \
        "$(awk '/^SwapFree:/ {print $2/1024/1024}' /proc/meminfo)"
fi

_xpipe_last_events="$(last -x 2>/dev/null)"

printf '\n\nMost Recent 3 Reboots\n%s%s\n' "$_xpipe_delimiter" "$_xpipe_delimiter"
_xpipe_events="$(printf '%s\n' "$_xpipe_last_events" | grep reboot | head -n 3)"
if [ -n "$_xpipe_events" ]; then
    printf '%s\n' "$_xpipe_events"
else
    printf 'No reboot events are recorded.\n'
fi

printf '\n\nMost Recent 3 Shutdowns\n%s%s\n' "$_xpipe_delimiter" "$_xpipe_delimiter"
_xpipe_events="$(printf '%s\n' "$_xpipe_last_events" | grep shutdown | head -n 3)"
if [ -n "$_xpipe_events" ]; then
    printf '%s\n' "$_xpipe_events"
else
    printf 'No shutdown events are recorded.\n'
fi

unset _xpipe_delimiter _xpipe_last_events _xpipe_events
