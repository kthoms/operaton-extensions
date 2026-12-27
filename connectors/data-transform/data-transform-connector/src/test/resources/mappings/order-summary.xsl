<?xml version="1.0" encoding="UTF-8"?>
<!--
  Copyright 2026 the Operaton Extensions contributors
  SPDX-License-Identifier: Apache-2.0
-->
<xsl:stylesheet version="1.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:o="http://example.org/orders" exclude-result-prefixes="o">
  <xsl:output method="xml" omit-xml-declaration="yes"/>
  <xsl:param name="currency" select="'EUR'"/>
  <xsl:template match="/o:order">
    <summary id="{@id}" currency="{$currency}" lines="{count(o:line)}">
      <xsl:for-each select="o:line">
        <item sku="{@sku}"><xsl:value-of select="@qty * o:price"/></item>
      </xsl:for-each>
    </summary>
  </xsl:template>
</xsl:stylesheet>
