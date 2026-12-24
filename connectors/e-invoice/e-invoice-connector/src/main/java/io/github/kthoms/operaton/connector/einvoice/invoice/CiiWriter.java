/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.einvoice.invoice;

import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Line;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Party;
import io.github.kthoms.operaton.connector.einvoice.invoice.EInvoice.Payment;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Date;
import org.mustangproject.BankDetails;
import org.mustangproject.Contact;
import org.mustangproject.Invoice;
import org.mustangproject.Item;
import org.mustangproject.LegalOrganisation;
import org.mustangproject.Product;
import org.mustangproject.SchemedID;
import org.mustangproject.TradeParty;
import org.mustangproject.ZUGFeRD.Profiles;
import org.mustangproject.ZUGFeRD.ZUGFeRD2PullProvider;

/**
 * Writes a CII invoice with the Mustang library ({@code ZUGFeRD2PullProvider}): the XML of ZUGFeRD 2, Factur-X and
 * XRechnung CII. Mustang formats dates with {@code SimpleDateFormat} in the JVM's default time zone and locale, so the
 * dates are handed over as midnight of that zone (the day survives) and {@link EInvoiceService} reads the written
 * document back and refuses one whose values differ from the input, which catches a default locale that writes years
 * differently. Stateless apart from the Mustang objects it creates per call, so thread-safe.
 */
final class CiiWriter {

    private CiiWriter() {}

    /**
     * @param invoice the invoice to write, as read by {@link InvoiceMapper#fromMap}
     * @param profile the profile to write
     * @return the XML as UTF-8 bytes
     * @throws EInvoiceDataException when the library cannot write the invoice
     */
    static byte[] write(EInvoice invoice, Profile profile) {
        Invoice mustang = toMustang(invoice);
        try {
            ZUGFeRD2PullProvider provider = new ZUGFeRD2PullProvider();
            provider.setProfile(Profiles.getByName(profile.name()));
            provider.generateXML(mustang);
            byte[] xml = provider.getXML();
            if (xml == null || xml.length == 0) {
                throw new EInvoiceDataException("The Mustang library wrote no XML for the invoice");
            }
            return xml;
        } catch (EInvoiceOperationException e) {
            throw e;
        } catch (RuntimeException e) {
            throw EInvoiceDataException.libraryFailure("The invoice cannot be written as CII XML", e);
        }
    }

    static Invoice toMustang(EInvoice invoice) {
        Invoice mustang = new Invoice();
        mustang.setNumber(invoice.number());
        mustang.setDocumentCode(invoice.typeCode());
        mustang.setIssueDate(date(invoice.issueDate()));
        if (invoice.dueDate() != null) {
            mustang.setDueDate(date(invoice.dueDate()));
        }
        if (invoice.deliveryDate() != null) {
            mustang.setDeliveryDate(date(invoice.deliveryDate()));
        }
        mustang.setCurrency(invoice.currency());
        if (invoice.buyerReference() != null) {
            mustang.setReferenceNumber(invoice.buyerReference());
        }
        if (invoice.note() != null) {
            mustang.addNote(invoice.note());
        }
        // Mustang writes a German or English sentence of its own when a due date has no terms text
        if (invoice.paymentTerms() != null) {
            mustang.setPaymentTermDescription(invoice.paymentTerms());
        } else if (invoice.dueDate() != null) {
            mustang.setPaymentTermDescription("Payment due by " + invoice.dueDate());
        }
        TradeParty seller = party(invoice.seller());
        Payment payment = invoice.payment();
        if (payment != null) {
            BankDetails bank = new BankDetails(payment.iban(), payment.bic());
            bank.setPaymentMeansCode(payment.meansCode());
            if (payment.accountName() != null) {
                bank.setAccountName(payment.accountName());
            }
            seller.addBankDetails(bank);
        }
        mustang.setSender(seller);
        mustang.setRecipient(party(invoice.buyer()));
        for (Line line : invoice.lines()) {
            Product product = new Product(line.name(), line.description(), line.unitCode(), line.vatRate());
            product.setTaxCategoryCode(line.vatCategory());
            Item item = new Item(product, line.unitPrice(), line.quantity());
            item.setId(line.id());
            mustang.addItem(item);
        }
        return mustang;
    }

    private static TradeParty party(Party party) {
        TradeParty result =
                new TradeParty(party.name(), party.street(), party.postalCode(), party.city(), party.country());
        if (party.additionalStreet() != null) {
            result.setAdditionalAddress(party.additionalStreet());
        }
        if (party.vatId() != null) {
            result.addVATID(party.vatId());
        }
        if (party.taxNumber() != null) {
            result.addTaxID(party.taxNumber());
        }
        if (party.legalId() != null) {
            result.setLegalOrganisation(new LegalOrganisation(party.legalId()));
        }
        if (party.endpointId() != null) {
            result.setUriUniversalCommunicationIDScheme(new SchemedID(party.endpointScheme(), party.endpointId()));
        }
        if (party.contactName() != null || party.contactPhone() != null || party.contactEmail() != null) {
            result.setContact(new Contact(party.contactName(), party.contactPhone(), party.contactEmail()));
        }
        return result;
    }

    private static Date date(LocalDate date) {
        return Date.from(date.atStartOfDay(ZoneId.systemDefault()).toInstant());
    }
}
