/*
 * Copyright 2026 the Operaton Extensions contributors
 * SPDX-License-Identifier: Apache-2.0
 */
package io.github.kthoms.operaton.connector.ical.calendar;

import io.github.kthoms.operaton.connector.ical.calendar.IcalService.AttendeeInput;
import io.github.kthoms.operaton.connector.ical.calendar.IcalService.CreateRequest;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.Temporal;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import net.fortuna.ical4j.model.Calendar;
import net.fortuna.ical4j.model.DateList;
import net.fortuna.ical4j.model.ParameterList;
import net.fortuna.ical4j.model.Property;
import net.fortuna.ical4j.model.Recur;
import net.fortuna.ical4j.model.TimeZoneRegistry;
import net.fortuna.ical4j.model.TimeZoneRegistryFactory;
import net.fortuna.ical4j.model.component.VEvent;
import net.fortuna.ical4j.model.component.VTimeZone;
import net.fortuna.ical4j.model.parameter.Cn;
import net.fortuna.ical4j.model.parameter.PartStat;
import net.fortuna.ical4j.model.parameter.Role;
import net.fortuna.ical4j.model.parameter.Rsvp;
import net.fortuna.ical4j.model.parameter.TzId;
import net.fortuna.ical4j.model.property.Attendee;
import net.fortuna.ical4j.model.property.Description;
import net.fortuna.ical4j.model.property.DtStamp;
import net.fortuna.ical4j.model.property.ExDate;
import net.fortuna.ical4j.model.property.Location;
import net.fortuna.ical4j.model.property.Method;
import net.fortuna.ical4j.model.property.Organizer;
import net.fortuna.ical4j.model.property.ProdId;
import net.fortuna.ical4j.model.property.RRule;
import net.fortuna.ical4j.model.property.Sequence;
import net.fortuna.ical4j.model.property.Status;
import net.fortuna.ical4j.model.property.Uid;
import net.fortuna.ical4j.model.property.Version;
import net.fortuna.ical4j.validate.ValidationException;

/**
 * Builds a calendar with one event for a publication, an invitation (METHOD:REQUEST) or a cancellation
 * (METHOD:CANCEL) as RFC 5545 and RFC 5546 describe them. Stateless and thread-safe.
 */
final class EventWriter {

    /**
     * An address that is valid inside a {@code mailto:} URI as it is written: ASCII letters, digits and
     * {@code . _ ~ ! $ ' * + = & -} in the local part (no {@code ? % # / | { } ^} or backtick: a {@code ?} would add
     * header fields to the mailto URI, the others are not legal in a URI), and a dotted host name with ASCII labels
     * (an international name is written in punycode).
     */
    static final Pattern EMAIL = Pattern.compile(
            "[A-Za-z0-9._~!$'*+=&-]+@[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?(?:\\.[A-Za-z0-9](?:[A-Za-z0-9-]*[A-Za-z0-9])?)*");

    private static final int MAX_UID_LENGTH = 255;

    private EventWriter() {}

    /** The created calendar text. */
    record Created(byte[] bytes, String uid, String method) {}

    static Created write(CreateRequest request, Settings settings, Clock clock) {
        String method = method(request.method());
        String uid = request.uid();
        if (uid == null) {
            if (method.equals(Method.VALUE_CANCEL)) {
                throw new IcalOperationException(
                        "Parameter 'uid' is required for the method CANCEL: it names the event to cancel");
            }
            uid = UUID.randomUUID() + "@operaton";
        } else {
            if (uid.isBlank()) {
                throw new IcalOperationException("Parameter 'uid' must not be blank: leave it out for a generated UID");
            }
            requireText("uid", uid, MAX_UID_LENGTH, true);
        }
        if (method.equals(Method.VALUE_CANCEL) && request.sequence() == null) {
            throw new IcalOperationException(
                    "Parameter 'sequence' is required for the method CANCEL: it must be higher than the sequence of the last message sent for the event");
        }
        int sequence = request.sequence() == null ? 0 : request.sequence();
        if (sequence < 0) {
            throw new IcalOperationException("Parameter 'sequence' must not be negative");
        }
        requireText("summary", request.summary(), 1000, true);
        optionalText("location", request.location(), 1000);
        optionalText("description", request.description(), 20_000);
        boolean invitation = !method.equals(Method.VALUE_PUBLISH);
        List<AttendeeInput> attendees = request.attendees();
        if (!invitation && request.organizer() == null) {
            throw new IcalOperationException(
                    "The method PUBLISH needs the parameter 'organizer' (RFC 5546, section 3.2.1: a published event has an ORGANIZER)");
        }
        if (invitation && (request.organizer() == null || attendees.isEmpty())) {
            throw new IcalOperationException(
                    "The method %s needs the parameters 'organizer' and 'attendees' (at least one)".formatted(method));
        }
        if (!invitation && !attendees.isEmpty()) {
            throw new IcalOperationException(
                    "Parameter 'attendees' needs the method REQUEST or CANCEL: PUBLISH carries no attendees (RFC 5546)");
        }
        if (request.organizer() == null && request.organizerName() != null) {
            throw new IcalOperationException("Parameter 'organizerName' needs 'organizer'");
        }
        String status = request.status();
        if (method.equals(Method.VALUE_CANCEL)) {
            if (status != null && !status.equals(Status.VALUE_CANCELLED)) {
                throw new IcalOperationException(
                        "Parameter 'status' must be CANCELLED, or absent, for the method CANCEL");
            }
            status = Status.VALUE_CANCELLED;
        }

        Schedule times = Schedule.of(request);
        VEvent event = new VEvent(times.start(), times.end(), request.summary().trim());
        event.replace(new DtStamp(clock.instant().truncatedTo(ChronoUnit.SECONDS)));
        event.add(new Uid(uid));
        event.add(new Sequence(sequence));
        if (status != null) {
            event.add(new Status(status));
        }
        if (request.location() != null) {
            event.add(new Location(normalize(request.location())));
        }
        if (request.description() != null) {
            event.add(new Description(normalize(request.description())));
        }
        if (request.organizer() != null) {
            Organizer organizer = new Organizer(mailto(request.organizer()));
            if (request.organizerName() != null) {
                organizer.add(new Cn(name("organizerName", request.organizerName())));
            }
            event.add(organizer);
        }
        for (AttendeeInput input : attendees) {
            Attendee attendee = new Attendee(mailto(input.email()));
            attendee.add(new Role(role(input.role())));
            if (input.name() != null) {
                attendee.add(new Cn(name("attendees", input.name())));
            }
            if (method.equals(Method.VALUE_REQUEST)) {
                attendee.add(PartStat.NEEDS_ACTION);
                attendee.add(new Rsvp(input.rsvp() == null || input.rsvp()));
            }
            event.add(attendee);
        }
        if (request.recurrence() != null) {
            event.add(recurrence(request.recurrence()));
        }
        if (!request.exceptionDates().isEmpty()) {
            if (request.recurrence() == null) {
                throw new IcalOperationException("Parameter 'exceptionDates' needs 'recurrence'");
            }
            event.add(exceptionDates(request.exceptionDates(), times));
        }

        Calendar calendar = new Calendar();
        calendar.add(new ProdId(settings.prodId()));
        calendar.add(new Version(new ParameterList(), Version.VALUE_2_0));
        calendar.add(new Method(method));
        if (times.zone() != null) {
            calendar.add(timeZone(times.zone()));
        }
        calendar.add(event);
        try {
            calendar.validate();
        } catch (ValidationException e) {
            throw IcalOperationException.libraryFailure("The event does not form a valid iCalendar text", e);
        }
        byte[] bytes = calendar.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > settings.maxDocumentBytes()) {
            throw new IcalOperationException("The calendar is larger than the limit of %d bytes (maxDocumentBytes)"
                    .formatted(settings.maxDocumentBytes()));
        }
        return new Created(bytes, uid, method);
    }

    private static String method(String value) {
        if (value == null) {
            return Method.VALUE_PUBLISH;
        }
        String method = value.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (method) {
            case Method.VALUE_PUBLISH, Method.VALUE_REQUEST, Method.VALUE_CANCEL -> method;
            default -> throw new IcalOperationException("Parameter 'method' must be PUBLISH, REQUEST or CANCEL");
        };
    }

    private static String role(String value) {
        if (value == null) {
            return "REQ-PARTICIPANT";
        }
        String role = value.trim().toUpperCase(java.util.Locale.ROOT);
        return switch (role) {
            case "CHAIR", "REQ-PARTICIPANT", "OPT-PARTICIPANT", "NON-PARTICIPANT" -> role;
            default ->
                throw new IcalOperationException(
                        "The role of an attendee must be CHAIR, REQ-PARTICIPANT, OPT-PARTICIPANT or NON-PARTICIPANT");
        };
    }

    private static URI mailto(String email) {
        String address = email.trim();
        if (address.regionMatches(true, 0, "mailto:", 0, 7)) {
            address = address.substring(7);
        }
        if (address.length() > 254
                || address.chars().anyMatch(Character::isISOControl)
                || !EMAIL.matcher(address).matches()) {
            throw badAddress(null);
        }
        try {
            return new URI("mailto:" + address);
        } catch (URISyntaxException | IllegalArgumentException e) {
            // the message of the exception quotes the address
            throw badAddress(e);
        }
    }

    private static IcalOperationException badAddress(Exception cause) {
        String message = "An organizer or attendee address is not an e-mail address such as alice@example.com";
        return cause == null
                ? new IcalOperationException(message)
                : new IcalOperationException(message, new IcalOperationException.LibraryFailure(cause));
    }

    private static String name(String parameter, String value) {
        String name = value.trim();
        if (name.isEmpty()
                || name.length() > 200
                || name.chars().anyMatch(c -> Character.isISOControl(c) || c == '"')) {
            throw new IcalOperationException(
                    "A name in the parameter '%s' must be 1 to 200 characters without quotes or control characters"
                            .formatted(parameter));
        }
        return name;
    }

    private static RRule<Temporal> recurrence(String text) {
        // a line break in the rule could end the RRULE line and add properties to the file
        requireText("recurrence", text, 1000, true);
        String rule = text.trim();
        if (rule.regionMatches(true, 0, "RRULE:", 0, 6)) {
            rule = rule.substring(6);
        }
        try {
            return new RRule<>(new Recur<Temporal>(rule));
        } catch (RuntimeException e) {
            throw IcalOperationException.libraryFailure(
                    "Parameter 'recurrence' is not a valid recurrence rule such as FREQ=WEEKLY;COUNT=10", e);
        }
    }

    private static ExDate<Temporal> exceptionDates(List<Temporal> values, Schedule times) {
        List<Temporal> converted = new java.util.ArrayList<>(values.size());
        for (Temporal value : values) {
            converted.add(times.sameKind("exceptionDates", value));
        }
        ExDate<Temporal> exDate = new ExDate<>(new DateList<>(converted));
        if (times.zone() != null) {
            exDate.add(new TzId(times.zone().getId()));
        }
        return exDate;
    }

    private static VTimeZone timeZone(ZoneId zone) {
        TimeZoneRegistry registry = TimeZoneRegistryFactory.getInstance().createRegistry();
        net.fortuna.ical4j.model.TimeZone timeZone = registry.getTimeZone(zone.getId());
        if (timeZone == null) {
            throw new IcalOperationException(
                    "The time zone '%s' is not known to the iCalendar time zone registry".formatted(zone.getId()));
        }
        VTimeZone definition = timeZone.getVTimeZone();
        // the registry copy points at a download URL and carries a modification date: a consumer could fetch the
        // URL, and the date would make the output differ from run to run
        definition.getProperty(Property.TZURL).ifPresent(definition::remove);
        definition.getProperty(Property.LAST_MODIFIED).ifPresent(definition::remove);
        return definition;
    }

    private static void requireText(String name, String value, int max, boolean required) {
        if (value == null || value.isBlank()) {
            if (required) {
                throw new IcalOperationException("Parameter '%s' is required".formatted(name));
            }
            return;
        }
        if (value.length() > max || value.chars().anyMatch(Character::isISOControl)) {
            throw new IcalOperationException(
                    "Parameter '%s' must have at most %d characters and no control characters".formatted(name, max));
        }
    }

    private static void optionalText(String name, String value, int max) {
        if (value == null) {
            return;
        }
        if (value.length() > max
                || value.chars().anyMatch(c -> Character.isISOControl(c) && c != '\n' && c != '\r' && c != '\t')) {
            throw new IcalOperationException(
                    "Parameter '%s' must have at most %d characters and no control characters except line breaks and tabs"
                            .formatted(name, max));
        }
    }

    /** Line breaks as {@code \n}: iCal4j escapes them, a bare carriage return would end the content line. */
    private static String normalize(String text) {
        return text.replace("\r\n", "\n").replace('\r', '\n');
    }

    /** The start, end and zone of the event, in the types iCal4j writes. */
    private record Schedule(Temporal start, Temporal end, ZoneId zone) {

        static Schedule of(CreateRequest request) {
            Temporal start = request.start();
            if (start == null) {
                throw new IcalOperationException("Parameter 'start' is required");
            }
            ZoneId zone = request.zone();
            if (start instanceof LocalDate date) {
                return allDay(request, date);
            }
            if (start instanceof LocalDateTime && zone == null) {
                throw new IcalOperationException(
                        "Parameter 'start' has no offset: set 'timeZone' (or give a time with an offset such as 2026-03-05T09:00:00+01:00)");
            }
            ZoneId region = region(zone);
            Temporal first = convert(request.start(), region, "start");
            Temporal last;
            if (request.end() != null && request.duration() != null) {
                throw new IcalOperationException("Give 'end' or 'duration', not both");
            }
            if (request.end() != null) {
                if (request.end() instanceof LocalDate) {
                    throw new IcalOperationException("Parameter 'end' is a date but 'start' is a date-time");
                }
                last = convert(request.end(), region, "end");
            } else if (request.duration() != null) {
                Duration duration = request.duration();
                if (duration.isZero() || duration.isNegative()) {
                    throw new IcalOperationException(
                            "Parameter 'duration' must be a positive ISO-8601 duration such as PT1H");
                }
                last = first.plus(duration);
            } else {
                throw new IcalOperationException("Give 'end' or 'duration': an event with a time needs one of them");
            }
            Instant a = instant(first);
            Instant b = instant(last);
            if (!b.isAfter(a)) {
                throw new IcalOperationException("The end of the event must be after its start");
            }
            return new Schedule(first, last, region == ZoneOffset.UTC ? null : region);
        }

        private static Schedule allDay(CreateRequest request, LocalDate start) {
            LocalDate end;
            if (request.end() != null && request.duration() != null) {
                throw new IcalOperationException("Give 'end' or 'duration', not both");
            }
            if (request.end() != null) {
                if (!(request.end() instanceof LocalDate date)) {
                    throw new IcalOperationException("Parameter 'end' must be a date when 'start' is a date");
                }
                end = date;
            } else if (request.duration() != null) {
                Duration duration = request.duration();
                if (duration.isNegative() || duration.isZero() || duration.toSeconds() % 86_400 != 0) {
                    throw new IcalOperationException(
                            "Parameter 'duration' of an all-day event must be a whole number of days such as P2D");
                }
                end = start.plusDays(duration.toDays());
            } else {
                end = start.plusDays(1);
            }
            if (!end.isAfter(start)) {
                throw new IcalOperationException(
                        "The end of an all-day event is the day after its last day and must be after its start");
            }
            if (request.zone() != null) {
                throw new IcalOperationException("Parameter 'timeZone' does not apply to an all-day event");
            }
            return new Schedule(start, end, null);
        }

        private static ZoneId region(ZoneId zone) {
            if (zone == null || zone.normalized().equals(ZoneOffset.UTC)) {
                return ZoneOffset.UTC;
            }
            if (zone instanceof ZoneOffset || zone.getRules().isFixedOffset()) {
                throw new IcalOperationException(
                        "Parameter 'timeZone' must be a region such as Europe/Berlin, or UTC, not a fixed offset");
            }
            return zone;
        }

        private static Temporal convert(Temporal value, ZoneId region, String name) {
            if (value instanceof LocalDateTime local) {
                return region == ZoneOffset.UTC ? OffsetDateTime.of(local, ZoneOffset.UTC) : local.atZone(region);
            }
            Instant instant = instant(value);
            return region == ZoneOffset.UTC
                    ? OffsetDateTime.ofInstant(instant, ZoneOffset.UTC)
                    : ZonedDateTime.ofInstant(instant, region);
        }

        private static Instant instant(Temporal value) {
            if (value instanceof ZonedDateTime zoned) {
                return zoned.toInstant();
            }
            if (value instanceof OffsetDateTime offset) {
                return offset.toInstant();
            }
            return (Instant) value;
        }

        /** A value of {@code exceptionDates} in the kind of the event's start: a date, or a date-time in its zone. */
        Temporal sameKind(String name, Temporal value) {
            if (start instanceof LocalDate) {
                if (!(value instanceof LocalDate)) {
                    throw new IcalOperationException(
                            "Parameter '%s' must contain dates when 'start' is a date".formatted(name));
                }
                return value;
            }
            if (value instanceof LocalDate) {
                throw new IcalOperationException(
                        "Parameter '%s' must contain date-times when 'start' is a date-time".formatted(name));
            }
            ZoneId region = zone == null ? ZoneOffset.UTC : zone;
            return convert(value, region, name);
        }
    }
}
