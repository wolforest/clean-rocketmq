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

# Set the kernel free memory water marks (Linux only, run as root):
#   sudo sh bin/utils/setcache.sh [extra_free_kbytes(GB)] min_free_kbytes(GB)
#   sudo sh bin/utils/setcache.sh 1        # min_free_kbytes = 1 GB
#
# vm.swappiness is kept in sync with bin/utils/os.sh (1).

if [ "$(uname)" != "Linux" ]; then
    echo "ERROR: setcache.sh is for Linux, this is $(uname) !!" >&2
    exit 1
fi

if [ "$(id -u)" != "0" ]; then
    echo "ERROR: run setcache.sh as root !!" >&2
    exit 1
fi

export PATH="$PATH:/sbin"

#
# GB
#
change_free_cache()
{
    # vm.extra_free_kbytes was removed from the kernel, the argument is kept
    # for compatibility and ignored
    extra=$1
    min=$2

    if [ -n "$extra" ]; then
        echo "WARN: vm.extra_free_kbytes is not supported by the kernel, ignoring ${extra} GB" >&2
    fi

    sysctl -w vm.min_free_kbytes=$((min * 1000000))
    sysctl -w vm.swappiness=1
}

case $# in
    1)
        min=$1
        ;;
    2)
        extra=$1
        min=$2
        ;;
    *)
        echo "Usage: $0 [extra_free_kbytes(GB)] min_free_kbytes(GB)" >&2
        echo "Example: $0 1" >&2
        exit 1
        ;;
esac

change_free_cache "$extra" "$min"
