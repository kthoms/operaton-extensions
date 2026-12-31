/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.barcode.operation;

import io.github.kthoms.operaton.connector.barcode.BarcodeConnectorException;
import io.github.kthoms.operaton.connector.barcode.internal.ImageInput;
import io.github.kthoms.operaton.connector.barcode.internal.LongText;
import io.github.kthoms.operaton.connector.barcode.internal.Outputs;
import io.github.kthoms.operaton.connector.barcode.internal.Values;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeService;
import io.github.kthoms.operaton.connector.barcode.service.BarcodeType;
import io.github.kthoms.operaton.connector.barcode.service.ImageFormat;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.operaton.bpm.engine.delegate.DelegateExecution;
import org.operaton.bpm.engine.impl.context.Context;

/**
 * Executes one operation from its parameters; shared by the {@code barcode-encode} and {@code barcode-decode}
 * connectors and the {@code barcodeEncode} and {@code barcodeDecode} delegates. All values may come from literal BPMN
 * input parameters (strings); an unknown parameter is rejected.
 *
 * <p>{@link Operation#ENCODE} parameters: {@value #FORMAT} and {@value #CONTENT} (required); {@value #IMAGE_FORMAT},
 * {@value #WIDTH}, {@value #HEIGHT}, {@value #MARGIN}, {@value #ERROR_CORRECTION}, {@value #GS1}, {@value #FILE_NAME},
 * {@value #IMAGE_VARIABLE}. Outputs: {@code image} (the PNG or SVG bytes), {@code mediaType}, {@code fileName},
 * {@code format}, {@code imageFormat}, {@code width}, {@code height}.
 *
 * <p>{@link Operation#DECODE} parameters: {@value #IMAGE} (required: a file variable, a byte array or a stream);
 * {@value #FORMATS}, {@value #TRY_HARDER}, {@value #CODE39_EXTENDED} (read Code 39 as Extended Code 39, default
 * {@code false}), {@value #TEXT_VARIABLE}, {@value #GS1_ELEMENTS_VARIABLE}. Outputs: {@code found}, and when a
 * barcode was found {@code text}, {@code format}, {@code gs1}, {@code gs1Text} and {@code gs1Elements} (the last two
 * only for a GS1 barcode) and {@code gs1Error} ({@code GS1_INVALID} for a barcode that declares GS1 element strings
 * that cannot be parsed: then {@code found} is {@code true}, {@code gs1} is {@code false} and the job does not fail);
 * every output that does not apply is {@code null}.
 *
 * <p>{@value #IMAGE_VARIABLE}, {@value #TEXT_VARIABLE} and {@value #GS1_ELEMENTS_VARIABLE} name a process variable of
 * the calling activity's scope that the operation sets through the conversion the delegates apply to their outputs
 * ({@link Outputs}): a file variable for the image, a JSON object value for a text over the string-variable-limit and
 * for the element map. They are the way for a connector to store these values, because the output mapping of a
 * connector reads its response as plain values (see {@link Surface}). Stateless apart from the thread-safe service.
 */
public final class BarcodeAction {

    public static final String FORMAT = "format";
    public static final String CONTENT = "content";
    public static final String IMAGE_FORMAT = "imageFormat";
    public static final String WIDTH = "width";
    public static final String HEIGHT = "height";
    public static final String MARGIN = "margin";
    public static final String ERROR_CORRECTION = "errorCorrection";
    public static final String GS1 = "gs1";
    public static final String FILE_NAME = "fileName";
    public static final String IMAGE_VARIABLE = "imageVariable";

    public static final String IMAGE = "image";
    public static final String FORMATS = "formats";
    public static final String TRY_HARDER = "tryHarder";
    public static final String CODE39_EXTENDED = "code39Extended";
    public static final String TEXT_VARIABLE = "textVariable";
    public static final String GS1_ELEMENTS_VARIABLE = "gs1ElementsVariable";

    /** The parameters of {@link Operation#ENCODE}. */
    public static final List<String> ENCODE_PARAMETERS = List.of(
            FORMAT, CONTENT, IMAGE_FORMAT, WIDTH, HEIGHT, MARGIN, ERROR_CORRECTION, GS1, FILE_NAME, IMAGE_VARIABLE);

    /** The parameters of {@link Operation#DECODE}. */
    public static final List<String> DECODE_PARAMETERS =
            List.of(IMAGE, FORMATS, TRY_HARDER, CODE39_EXTENDED, TEXT_VARIABLE, GS1_ELEMENTS_VARIABLE);

    /** The two operations. */
    public enum Operation {
        /** Generate a barcode image. */
        ENCODE,
        /** Decode a barcode from an image. */
        DECODE;

        /** The parameters of the operation. */
        public List<String> parameters() {
            return this == ENCODE ? ENCODE_PARAMETERS : DECODE_PARAMETERS;
        }
    }

    /** Who receives the outputs. */
    public enum Surface {
        /**
         * A connector: its outputs are read by an output parameter mapping as plain values, which an engine stores as
         * string variables, so a decoded text longer than the string-variable-limit is refused unless
         * {@code textVariable} names the variable to store it in.
         */
        CONNECTOR,
        /** A delegate, which converts every output itself. */
        DELEGATE
    }

    private BarcodeAction() {}

    /**
     * Runs the operation.
     *
     * @param execution the calling activity's execution; {@code null} when there is none, which makes the
     *     {@code ...Variable} parameters fail
     * @param stringVariableLimit the longest text stored as a string variable, see {@link LongText#checkLimit}
     * @throws BarcodeConnectorException for an unknown parameter, invalid input, a failing operation or, for the
     *     {@link Surface#CONNECTOR}, a text over {@code stringVariableLimit} without {@value #TEXT_VARIABLE}
     */
    public static Map<String, Object> execute(
            BarcodeService service,
            Operation operation,
            Map<String, Object> parameters,
            DelegateExecution execution,
            int stringVariableLimit,
            Surface surface) {
        for (String name : parameters.keySet()) {
            if (!operation.parameters().contains(name)) {
                throw new BarcodeConnectorException("Unknown parameter '%s' for the %s operation; known: %s"
                        .formatted(name, operation, operation.parameters()));
            }
        }
        return operation == Operation.ENCODE
                ? encode(service, parameters, execution)
                : decode(service, parameters, execution, stringVariableLimit, surface);
    }

    private static Map<String, Object> encode(
            BarcodeService service, Map<String, Object> parameters, DelegateExecution execution) {
        BarcodeType type = BarcodeType.parse(Values.requireString(parameters, FORMAT), FORMAT);
        String imageFormatName = Values.string(parameters, IMAGE_FORMAT);
        ImageFormat imageFormat = imageFormatName == null ? null : ImageFormat.parse(imageFormatName, IMAGE_FORMAT);
        Object content = parameters.get(CONTENT);
        if (content != null && !(content instanceof CharSequence)) {
            throw new BarcodeConnectorException("Parameter 'content' must be a string, got %s"
                    .formatted(content.getClass().getName()));
        }
        String errorCorrection = parameters.get(ERROR_CORRECTION) == null
                ? null
                : String.valueOf(parameters.get(ERROR_CORRECTION)).trim();
        Boolean gs1 = Values.bool(parameters, GS1);
        BarcodeService.EncodedImage image = service.encode(new BarcodeService.EncodeRequest(
                type,
                content == null ? null : content.toString(),
                imageFormat,
                Values.integer(parameters, WIDTH),
                Values.integer(parameters, HEIGHT),
                Values.integer(parameters, MARGIN),
                errorCorrection,
                gs1 != null && gs1));
        String fileName = Values.string(parameters, FILE_NAME);
        if (fileName == null) {
            fileName = "barcode." + image.format().extension();
        }
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("image", image.bytes());
        outputs.put("mediaType", image.format().mediaType());
        outputs.put("fileName", fileName);
        outputs.put("format", type.name());
        outputs.put("imageFormat", image.format().name());
        outputs.put("width", image.width());
        outputs.put("height", image.height());
        String variable = Values.string(parameters, IMAGE_VARIABLE);
        if (variable != null) {
            requireExecution(execution, IMAGE_VARIABLE)
                    .setVariable(
                            variable,
                            Outputs.image(
                                    image.bytes(), fileName, image.format().mediaType()));
        }
        return outputs;
    }

    private static Map<String, Object> decode(
            BarcodeService service,
            Map<String, Object> parameters,
            DelegateExecution execution,
            int stringVariableLimit,
            Surface surface) {
        byte[] image =
                ImageInput.read(IMAGE, parameters.get(IMAGE), service.settings().maxImageBytes());
        List<String> names = Values.names(parameters, FORMATS);
        List<BarcodeType> types = new ArrayList<>();
        if (names != null) {
            for (String name : names) {
                types.add(BarcodeType.parse(name, FORMATS));
            }
        }
        Boolean tryHarder = Values.bool(parameters, TRY_HARDER);
        Boolean code39Extended = Values.bool(parameters, CODE39_EXTENDED);
        BarcodeService.Decoded decoded =
                service.decode(image, types, tryHarder == null || tryHarder, code39Extended != null && code39Extended);
        Map<String, Object> outputs = new LinkedHashMap<>();
        outputs.put("found", decoded.found());
        outputs.put("text", decoded.text());
        outputs.put("format", decoded.type() == null ? null : decoded.type().name());
        outputs.put("gs1", decoded.found() ? decoded.gs1() : null);
        outputs.put("gs1Text", decoded.gs1Text());
        outputs.put("gs1Elements", decoded.gs1Elements());
        outputs.put("gs1Error", decoded.gs1Error());
        String textVariable = Values.string(parameters, TEXT_VARIABLE);
        String elementsVariable = Values.string(parameters, GS1_ELEMENTS_VARIABLE);
        if (surface == Surface.CONNECTOR) {
            if (textVariable == null && decoded.text() != null && decoded.text().length() > stringVariableLimit) {
                throw new BarcodeConnectorException(("The decoded text has %d characters, more than the"
                                + " string-variable-limit of %d that a string variable of the process can hold: name a"
                                + " variable to store it in with the parameter textVariable")
                        .formatted(decoded.text().length(), stringVariableLimit));
            }
            // textVariable receives the encoded text, not gs1Text: only gs1ElementsVariable holds the GS1 data of a
            // gs1Text that is longer than the limit (the encoded text is shorter than gs1Text by two characters per
            // element), so a mapped ${gs1Text} output cannot fail late
            if (elementsVariable == null
                    && decoded.gs1Text() != null
                    && decoded.gs1Text().length() > stringVariableLimit) {
                throw new BarcodeConnectorException(("The GS1 text has %d characters, more than the"
                                + " string-variable-limit of %d: name a variable with the parameter"
                                + " gs1ElementsVariable to store the GS1 data in, or use the barcodeDecode delegate,"
                                + " which stores it as a JSON object value")
                        .formatted(decoded.gs1Text().length(), stringVariableLimit));
            }
        }
        if (textVariable != null) {
            requireExecution(execution, TEXT_VARIABLE)
                    .setVariable(
                            textVariable,
                            Outputs.value(
                                    decoded.text(), stringVariableLimit, Context.getProcessEngineConfiguration()));
        }
        if (elementsVariable != null) {
            requireExecution(execution, GS1_ELEMENTS_VARIABLE)
                    .setVariable(
                            elementsVariable,
                            decoded.gs1Elements() == null
                                    ? null
                                    : Outputs.value(
                                            decoded.gs1Elements(),
                                            stringVariableLimit,
                                            Context.getProcessEngineConfiguration()));
        }
        return outputs;
    }

    private static DelegateExecution requireExecution(DelegateExecution execution, String parameter) {
        if (execution == null) {
            throw new BarcodeConnectorException(
                    "'%s' needs a process activity to store the variable in".formatted(parameter));
        }
        return execution;
    }
}
