#!/bin/sh
# Docker runs this every 30 seconds.
#
# Healthy: the app, its database and Redis all answer.
# Docker does not restart an unhealthy container by itself. So a backend that
# has answered before, and then is silent five times in a row, is stopped here
# and Docker starts it again. A missing database is no reason for that.
# Needs "init: true" in the compose file: nothing can stop process 1 from inside.
URL=http://localhost:8080/api/health

# Another file for every start of the container (22 = when process 1 started).
SILENT=/tmp/silent-$(cut -d' ' -f22 /proc/1/stat)

if wget -q -T 4 -O /dev/null $URL/live; then
    echo 0 > "$SILENT"
    exec wget -q -T 4 -O /dev/null $URL
fi

[ -f "$SILENT" ] || exit 1      # still starting
TIMES=$(($(cat "$SILENT") + 1))
echo $TIMES > "$SILENT"
if [ $TIMES -ge 5 ]; then
    APP=$(pidof java)
    kill -3 $APP                # writes what every thread does into the log
    sleep 2
    kill -9 $APP
fi
exit 1
