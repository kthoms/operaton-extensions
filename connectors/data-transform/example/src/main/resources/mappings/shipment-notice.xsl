<?xml version="1.0" encoding="UTF-8"?>
<!--
  Copyright 2026 the Operaton Extensions contributors
  SPDX-License-Identifier: Apache-2.0
-->
<!-- Renders the carrier's shipment notice as the text of the customer message. -->
<xsl:stylesheet version="1.0"
    xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
    xmlns:c="http://example.org/carrier">
  <xsl:output method="text" encoding="UTF-8"/>
  <xsl:param name="customerName"/>
  <xsl:template match="/c:ShipmentNotice">
    <xsl:text>Dear </xsl:text><xsl:value-of select="$customerName"/><xsl:text>,&#10;</xsl:text>
    <xsl:text>your order </xsl:text><xsl:value-of select="@orderRef"/>
    <xsl:text> has shipped in </xsl:text><xsl:value-of select="c:Parcels/@count"/>
    <xsl:text> parcel(s). Tracking number: </xsl:text><xsl:value-of select="c:Tracking/c:Number"/>
    <xsl:text> (</xsl:text><xsl:value-of select="c:Tracking/c:Url"/><xsl:text>)</xsl:text>
  </xsl:template>
</xsl:stylesheet>
