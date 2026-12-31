/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.rss.feed;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.UnknownHostException;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * Every branch of the internal-address rule, IPv4 and IPv6, at the edges of each range: address literals only, no DNS.
 */
class HostPolicyAddressTest {

    @ParameterizedTest(name = "{0} internal={1} ({2})")
    @CsvSource(delimiter = '|', textBlock = """
            0.0.0.0             | true  | this network
            0.255.255.255       | true  | this network, last
            1.0.0.1             | false | public
            9.255.255.255       | false | below 10/8
            10.0.0.1            | true  | private 10/8
            10.255.255.255      | true  | private 10/8, last
            11.0.0.1            | false | above 10/8
            100.63.255.255      | false | below carrier-grade NAT
            100.64.0.1          | true  | carrier-grade NAT
            100.127.255.255     | true  | carrier-grade NAT, last
            100.128.0.1         | false | above carrier-grade NAT
            127.0.0.1           | true  | loopback
            127.255.255.254     | true  | loopback, last
            169.254.169.254     | true  | link-local, metadata
            169.253.0.1         | false | below link-local
            169.255.0.1         | false | above link-local
            172.15.255.255      | false | below 172.16/12
            172.16.0.1          | true  | private 172.16/12
            172.31.255.255      | true  | private 172.16/12, last
            172.32.0.1          | false | above 172.16/12
            192.0.0.1           | true  | IETF protocol assignments
            192.0.1.1           | false | between 192.0.0/24 and 192.0.2/24
            192.0.2.1           | true  | TEST-NET-1
            192.0.3.1           | false | above TEST-NET-1
            192.168.0.1         | true  | private 192.168/16
            192.169.0.1         | false | above 192.168/16
            198.17.255.255      | false | below benchmarking
            198.18.0.1          | true  | benchmarking
            198.19.255.255      | true  | benchmarking, last
            198.20.0.1          | false | above benchmarking
            198.51.100.1        | true  | TEST-NET-2
            198.51.101.1        | false | above TEST-NET-2
            203.0.113.1         | true  | TEST-NET-3
            203.0.114.1         | false | above TEST-NET-3
            223.255.255.255     | false | last unicast
            224.0.0.1           | true  | multicast
            239.255.255.255     | true  | multicast, last
            240.0.0.1           | true  | reserved 240/4
            255.255.255.255     | true  | broadcast
            ::                  | true  | IPv6 unspecified
            ::1                 | true  | IPv6 loopback
            ::ffff:10.0.0.1     | true  | IPv4-mapped private
            ::ffff:8.8.8.8      | false | IPv4-mapped public
            ::10.0.0.1          | true  | IPv4-compatible private
            ::8.8.8.8           | false | IPv4-compatible public
            64:ff9b::a9fe:a9fe  | true  | NAT64 well-known, metadata
            64:ff9b::808:808    | false | NAT64 well-known, public
            64:ff9b:1::808:808  | true  | NAT64 local-use /48 as a whole
            64:ff9b:2::808:808  | false | outside the NAT64 prefixes
            2002:0a00:0001::1   | true  | 6to4 of 10.0.0.1
            2002:c000:0201::1   | true  | 6to4 of TEST-NET-1
            2002:0808:0808::1   | false | 6to4 of a public address
            2001:0:0808:0808::f5ff:fffe | true  | Teredo, client 10.0.0.1 (inverted)
            2001:0:0a00:0001::f7f7:f7f7 | true  | Teredo, server 10.0.0.1
            2001:0:0808:0808::f7f7:f7f7 | false | Teredo, server and client public
            2001:db8::1         | true  | documentation
            2001:db9::1         | false | public, next to documentation
            100::1              | true  | discard-only 100::/64
            100:0:0:1::1        | false | outside 100::/64
            fc00::1             | true  | unique-local
            fdff:ffff::1        | true  | unique-local, fd
            fe80::1             | true  | link-local
            febf::1             | true  | link-local, last
            fec0::1             | true  | site-local
            ff02::1             | true  | multicast
            2606:4700::1111     | false | public IPv6
            ::ffff:0:10.0.0.1   | true  | IPv4-translated private
            ::ffff:0:8.8.8.8    | false | IPv4-translated public
            2001:10::1          | true  | ORCHID
            2001:2f::1          | true  | ORCHIDv2 (2001:20::/28)
            2001:2::1           | true  | benchmarking 2001:2::/48
            2001:2:1::1         | false | outside benchmarking /48
            192.88.99.1         | true  | 6to4 relay anycast
            """)
    void addressIsJudged(String literal, boolean internal, String what) throws UnknownHostException {
        assertThat(HostPolicy.internal(InetAddress.getByName(literal))).as(what).isEqualTo(internal);
    }
}
