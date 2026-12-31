/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.example;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.entry;

import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeType;
import io.github.kthoms.operaton.connector.barcode.service.ImageFormat;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import org.operaton.bpm.engine.HistoryService;
import org.operaton.bpm.engine.RuntimeService;
import org.operaton.bpm.engine.TaskService;
import org.operaton.bpm.engine.runtime.ProcessInstance;
import org.operaton.bpm.engine.task.IdentityLink;
import org.operaton.bpm.engine.task.IdentityLinkType;
import org.operaton.bpm.engine.task.Task;
import org.operaton.bpm.engine.variable.Variables;
import org.operaton.bpm.engine.variable.value.FileValue;
import org.operaton.bpm.engine.variable.value.ObjectValue;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** The goods receipt end to end against PostgreSQL: read the shipping label, enter it by hand, print, put away. */
@SpringBootTest
@Testcontainers
class GoodsReceiptIT {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres =
            new PostgreSQLContainer("postgres:17-alpine").withTmpFs(Map.of("/var/lib/postgresql/data", "rw"));

    static final String SSCC = "340123451234567895";

    @Autowired
    RuntimeService runtimeService;

    @Autowired
    TaskService taskService;

    @Autowired
    HistoryService historyService;

    @Autowired
    BarcodeService barcodes;

    /** A photo of a shipping label: grey paper, lines of print, the barcode at an offset, saved as JPEG. */
    private byte[] photo(byte[] barcode) throws IOException {
        BufferedImage page = new BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = page.createGraphics();
        g.setColor(new Color(0xEE, 0xEC, 0xE6));
        g.fillRect(0, 0, page.getWidth(), page.getHeight());
        g.setColor(new Color(0x22, 0x22, 0x2A));
        for (int line = 0; line < 5; line++) {
            g.fillRect(40, 40 + line * 24, 260 + (line % 2) * 120, 10);
        }
        if (barcode != null) {
            g.drawImage(ImageIO.read(new ByteArrayInputStream(barcode)), 80, 260, null);
        }
        g.dispose();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(page, "jpg", out);
        return out.toByteArray();
    }

    private byte[] gs1_128(String content) {
        return barcodes.encode(new BarcodeService.EncodeRequest(
                        BarcodeType.CODE_128, content, ImageFormat.PNG, 640, 160, null, null, true))
                .bytes();
    }

    private ProcessInstance start(String businessKey, String fileName, String mimeType, byte[] image) {
        return runtimeService.startProcessInstanceByKey(
                "goods-receipt",
                businessKey,
                Variables.putValue(
                                "shippingLabel",
                                Variables.fileValue(fileName)
                                        .mimeType(mimeType)
                                        .file(image)
                                        .create())
                        .putValue("storageBin", "A-12-03"));
    }

    private Task waitingTask(ProcessInstance instance) {
        return taskService.createTaskQuery().processInstanceId(instance.getId()).singleResult();
    }

    private Set<String> candidateGroups(Task task) {
        return taskService.getIdentityLinksForTask(task.getId()).stream()
                .filter(link -> IdentityLinkType.CANDIDATE.equals(link.getType()))
                .map(IdentityLink::getGroupId)
                .collect(Collectors.toSet());
    }

    private void assertPalletLabel(ProcessInstance instance) throws IOException {
        FileValue label = runtimeService.getVariableTyped(instance.getId(), "palletLabel");
        assertThat(label.getFilename()).isEqualTo("pallet-" + SSCC + ".png");
        assertThat(label.getMimeType()).isEqualTo("image/png");
        byte[] png;
        try (InputStream in = label.getValue()) {
            png = in.readAllBytes();
        }
        BarcodeService.Decoded printed = barcodes.decode(png, List.of(BarcodeType.DATA_MATRIX), false);
        assertThat(printed.gs1()).isTrue();
        assertThat(printed.gs1Text()).isEqualTo("(00)" + SSCC + "(91)A-12-03");
    }

    private void putAwayAndAssertEnded(ProcessInstance instance) {
        Task task = waitingTask(instance);
        assertThat(task.getName()).isEqualTo("Put pallet away");
        assertThat(candidateGroups(task)).containsExactly("warehouse");
        taskService.complete(task.getId());
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("palletStored")
                        .finished()
                        .count())
                .isEqualTo(1);
    }

    @Test
    void aGs1ShippingLabelIsReadAndThePalletLabelPrintedWithoutManualEntry() throws IOException {
        ProcessInstance instance =
                start("gs1-label", "label.jpg", "image/jpeg", photo(gs1_128("(00)" + SSCC + "(400)PO-2026-0815")));

        assertThat(runtimeService.getVariable(instance.getId(), "labelFound")).isEqualTo(true);
        assertThat(runtimeService.getVariable(instance.getId(), "labelText"))
                .isEqualTo("(00)" + SSCC + "(400)PO-2026-0815");
        assertThat(runtimeService.getVariable(instance.getId(), "sscc")).isEqualTo(SSCC);
        assertThat(runtimeService.getVariable(instance.getId(), "orderNumber")).isEqualTo("PO-2026-0815");
        ObjectValue elements = runtimeService.getVariableTyped(instance.getId(), "labelElements");
        assertThat(elements.getSerializationDataFormat()).isEqualTo("application/json");
        @SuppressWarnings("unchecked")
        Map<String, Object> map = (Map<String, Object>) elements.getValue();
        assertThat(map).containsExactly(entry("00", SSCC), entry("400", "PO-2026-0815"));
        assertThat(historyService
                        .createHistoricActivityInstanceQuery()
                        .processInstanceId(instance.getId())
                        .activityId("enterSscc")
                        .count())
                .isZero();
        assertPalletLabel(instance);
        putAwayAndAssertEnded(instance);
    }

    @Test
    void aPhotoWithoutBarcodeGoesToTheClerkWhoTypesTheSscc() throws IOException {
        ProcessInstance instance = start("no-barcode", "label.jpg", "image/jpeg", photo(null));

        assertThat(runtimeService.getVariable(instance.getId(), "labelFound")).isEqualTo(false);
        assertThat(runtimeService.getVariable(instance.getId(), "sscc")).isNull();
        Task task = waitingTask(instance);
        assertThat(task.getName()).isEqualTo("Enter SSCC from label");
        assertThat(candidateGroups(task)).containsExactly("goods-receipt");

        taskService.complete(task.getId(), Variables.putValue("sscc", SSCC).putValue("orderNumber", "PO-2026-0816"));

        assertPalletLabel(instance);
        putAwayAndAssertEnded(instance);
    }

    @Test
    void aBarcodeThatIsNotGs1IsShownToTheClerk() throws IOException {
        byte[] qr = barcodes.encode(new BarcodeService.EncodeRequest(
                        BarcodeType.QR_CODE,
                        "https://carrier.example/t/4711",
                        ImageFormat.PNG,
                        240,
                        240,
                        null,
                        null,
                        false))
                .bytes();

        ProcessInstance instance = start("plain-qr", "label.jpg", "image/jpeg", photo(qr));

        assertThat(runtimeService.getVariable(instance.getId(), "labelFound")).isEqualTo(true);
        assertThat(runtimeService.getVariable(instance.getId(), "labelText"))
                .isEqualTo("https://carrier.example/t/4711");
        assertThat(runtimeService.getVariable(instance.getId(), "sscc")).isNull();
        assertThat(waitingTask(instance).getName()).isEqualTo("Enter SSCC from label");
    }

    @Test
    void aDocumentThatIsNoImageFailsLoudlyAndLeavesNoInstance() {
        byte[] pdf = "%PDF-1.7 delivery note".getBytes(StandardCharsets.US_ASCII);

        assertThatThrownBy(() -> start("not-an-image", "note.pdf", "application/pdf", pdf))
                .hasMessageContaining("Connector 'barcode-decode' failed: 'image' is not an image in a supported"
                        + " format (PNG, JPEG, GIF, BMP, TIFF, WBMP)");
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("not-an-image")
                        .count())
                .isZero();
    }

    @Test
    void anImageOverThePixelLimitIsRefusedBeforeItsPixelsAreDecoded() throws IOException {
        // 4000 x 4000 = 16 megapixels in a file of a few kilobytes: over the 12 megapixels of application.yaml
        BufferedImage huge = new BufferedImage(4000, 4000, BufferedImage.TYPE_BYTE_BINARY);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(huge, "png", out);

        assertThatThrownBy(() -> start("too-large", "huge.png", "image/png", out.toByteArray()))
                .hasMessageContaining("'image' has 4000 × 4000 = 16000000 pixels, more than the limit of 12000000"
                        + " (max-image-pixels)");
        assertThat(runtimeService
                        .createProcessInstanceQuery()
                        .processInstanceBusinessKey("too-large")
                        .count())
                .isZero();
    }
}
