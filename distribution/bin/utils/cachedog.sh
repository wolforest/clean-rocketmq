#!/bin/sh

# Licensed to the Apache Software Foundation (ASF) under one or more
# contributor license agreements.  See the NOTICE file distributed with
# this work for additional information regarding copyright ownership.
# The ASF licenses this file to You under the Apache License, Version 2.0
# (the "License"); you may not use this file except in compliance with
# the License.  You may obtain a copy of the License at
#
#     http://www.apache.org/licenses/LICENSE-2.0
#
# Unless required by applicable law or agreed to in writing, software
# distributed under the License is distributed on an "AS IS" BASIS,
# WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
# See the License for the specific language governing permissions and
# limitations under the License.

# Watch the Normal zone free pages and drop the page cache when they fall
# below the high water mark (Linux only, run as root):
#   sudo sh bin/utils/cachedog.sh
#
# WARNING: this is a last-resort tool. Dropping the cache also drops the pages
# the mmap based store keeps mapped, so the next reads hit the disk again and
# the latency spikes. It is not started by the launcher scripts on purpose.

if [ "$(uname)" != "Linux" ]; then
    echo "ERROR: cachedog.sh is for Linux, this is $(uname) !!" >&2
    exit 1
fi

if [ "$(id -u)" != "0" ]; then
    echo "ERROR: run cachedog.sh as root !!" >&2
    exit 1
fi

export PATH="$PATH:/sbin"

while true; do
    nr_free_pages=$(grep -F -A 10 Normal /proc/zoneinfo | grep nr_free_pages | awk -F ' ' '{print $2}')
    high=$(grep -F -A 10 Normal /proc/zoneinfo | grep high | awk -F ' ' '{print $2}')

    NOW_DATE=$(date +%D)
    NOW_TIME=$(date +%T)

    # /proc/zoneinfo may have no Normal zone (e.g. DMA32/Movable only), then
    # the parse above is empty and the numeric test would fail
    if [ -z "$nr_free_pages" ] || [ -z "$high" ]; then
        printf "%s %s [SKIP] cannot parse nr_free_pages/high from /proc/zoneinfo\n" "${NOW_DATE}" "${NOW_TIME}"
        sleep 1
        continue
    fi

    if [ "$nr_free_pages" -le "$high" ]; then
        sysctl -w vm.drop_caches=3
        nr_free_pages_new=$(grep -F -A 10 Normal /proc/zoneinfo | grep nr_free_pages | awk -F ' ' '{print $2}')

        printf "%s %s [CLEAN] nr_free_pages < high, clean cache. nr_free_pages=%s ====> nr_free_pages=%s\n" "${NOW_DATE}" "${NOW_TIME}" "${nr_free_pages}" "${nr_free_pages_new}"

        sysctl -w vm.drop_caches=1
        echo
        echo
        echo
    else
        printf "%s %s [NOTHING] nr_free_pages=%s high=%s\n" "${NOW_DATE}" "${NOW_TIME}" "${nr_free_pages}" "${high}"
    fi

    sleep 1
done
