package com.uniqueselect.contacts;

import android.content.ContentProviderOperation;
import android.content.ContentProviderResult;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.ContactsContract;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class ContactsStore {
    private static final String TAG = "ContactsStore";

    private ContactsStore() {}

    private static final class ContactRecord {
        long id;
        long rawContactId = -1;
        long primaryPhoneRowId = -1;
        long primaryEmailRowId = -1;
        long nameRowId = -1;
        long orgRowId = -1;
        long noteRowId = -1;
        String lookupKey = "";
        String displayName = "";
        String firstName = "";
        String lastName = "";
        String company = "";
        String note = "";
        boolean starred;
        final List<JSONObject> phones = new ArrayList<>();
        final List<JSONObject> emails = new ArrayList<>();
    }

    static JSONObject loadSnapshot(Context context, boolean hasRead, boolean hasWrite) {
        JSONObject result = new JSONObject();
        JSONArray contactsJson = new JSONArray();
        int starredCount = 0;
        int phoneCount = 0;
        int emailCount = 0;

        try {
            result.put("hasRead", hasRead);
            result.put("hasWrite", hasWrite);

            if (!hasRead) {
                result.put("total", 0);
                result.put("starred", 0);
                result.put("withPhone", 0);
                result.put("withEmail", 0);
                result.put("contacts", contactsJson);
                return result;
            }

            ContentResolver resolver = context.getContentResolver();
            LinkedHashMap<Long, ContactRecord> records = new LinkedHashMap<>();

            String[] contactCols = {
                    ContactsContract.Contacts._ID,
                    ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
                    ContactsContract.Contacts.STARRED,
                    ContactsContract.Contacts.LOOKUP_KEY
            };
            try (Cursor c = resolver.query(
                    ContactsContract.Contacts.CONTENT_URI,
                    contactCols,
                    null,
                    null,
                    ContactsContract.Contacts.DISPLAY_NAME_PRIMARY + " COLLATE NOCASE ASC")) {
                if (c != null) {
                    int idCol = c.getColumnIndex(ContactsContract.Contacts._ID);
                    int nameCol = c.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY);
                    int starCol = c.getColumnIndex(ContactsContract.Contacts.STARRED);
                    int keyCol = c.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY);
                    while (c.moveToNext()) {
                        long id = c.getLong(idCol);
                        ContactRecord rec = new ContactRecord();
                        rec.id = id;
                        rec.displayName = safe(c.getString(nameCol));
                        rec.starred = c.getInt(starCol) != 0;
                        rec.lookupKey = safe(c.getString(keyCol));
                        records.put(id, rec);
                    }
                }
            }

            if (!records.isEmpty()) {
                String[] dataCols = {
                        ContactsContract.Data._ID,
                        ContactsContract.Data.CONTACT_ID,
                        ContactsContract.Data.RAW_CONTACT_ID,
                        ContactsContract.Data.MIMETYPE,
                        ContactsContract.Data.DATA1,
                        ContactsContract.Data.DATA2,
                        ContactsContract.Data.DATA3
                };
                String selection = ContactsContract.Data.MIMETYPE + " IN (?,?,?,?,?)";
                String[] selectionArgs = {
                        ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE,
                        ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
                        ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE,
                        ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE
                };
                try (Cursor d = resolver.query(
                        ContactsContract.Data.CONTENT_URI,
                        dataCols,
                        selection,
                        selectionArgs,
                        ContactsContract.Data.IS_PRIMARY + " DESC, " + ContactsContract.Data._ID + " ASC")) {
                    if (d != null) {
                        int rowIdCol = d.getColumnIndex(ContactsContract.Data._ID);
                        int cidCol = d.getColumnIndex(ContactsContract.Data.CONTACT_ID);
                        int rawCol = d.getColumnIndex(ContactsContract.Data.RAW_CONTACT_ID);
                        int mimeCol = d.getColumnIndex(ContactsContract.Data.MIMETYPE);
                        int d1Col = d.getColumnIndex(ContactsContract.Data.DATA1);
                        int d2Col = d.getColumnIndex(ContactsContract.Data.DATA2);
                        int d3Col = d.getColumnIndex(ContactsContract.Data.DATA3);

                        while (d.moveToNext()) {
                            long cid = d.getLong(cidCol);
                            ContactRecord rec = records.get(cid);
                            if (rec == null) continue;
                            long rowId = d.getLong(rowIdCol);
                            long rawId = d.getLong(rawCol);
                            if (rec.rawContactId < 0) rec.rawContactId = rawId;

                            String mime = d.getString(mimeCol);
                            String d1 = safe(d.getString(d1Col));
                            String d2 = safe(d.getString(d2Col));
                            String d3 = safe(d.getString(d3Col));

                            if (ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE.equals(mime)) {
                                if (rec.nameRowId < 0) {
                                    rec.nameRowId = rowId;
                                    rec.firstName = d2;
                                    rec.lastName = d3;
                                    if (rec.displayName.isEmpty() && !d1.isEmpty()) rec.displayName = d1;
                                }
                            } else if (ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE.equals(mime)) {
                                if (!d1.isEmpty()) {
                                    int type = parseInt(d2, ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE);
                                    if (rec.primaryPhoneRowId < 0) rec.primaryPhoneRowId = rowId;
                                    JSONObject p = new JSONObject();
                                    p.put("number", d1);
                                    p.put("type", type);
                                    p.put("label", phoneTypeLabel(type, d3));
                                    rec.phones.add(p);
                                }
                            } else if (ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE.equals(mime)) {
                                if (!d1.isEmpty()) {
                                    int type = parseInt(d2, ContactsContract.CommonDataKinds.Email.TYPE_HOME);
                                    if (rec.primaryEmailRowId < 0) rec.primaryEmailRowId = rowId;
                                    JSONObject e = new JSONObject();
                                    e.put("address", d1);
                                    e.put("type", type);
                                    e.put("label", emailTypeLabel(type, d3));
                                    rec.emails.add(e);
                                }
                            } else if (ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE.equals(mime)) {
                                if (rec.orgRowId < 0) {
                                    rec.orgRowId = rowId;
                                    rec.company = d1;
                                }
                            } else if (ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE.equals(mime)) {
                                if (rec.noteRowId < 0) {
                                    rec.noteRowId = rowId;
                                    rec.note = d1;
                                }
                            }
                        }
                    }
                }
            }

            for (ContactRecord rec : records.values()) {
                if (rec.starred) starredCount++;
                if (!rec.phones.isEmpty()) phoneCount++;
                if (!rec.emails.isEmpty()) emailCount++;

                String name = rec.displayName;
                if (name.isEmpty()) {
                    name = (rec.firstName + " " + rec.lastName).trim();
                }
                if (name.isEmpty() && !rec.phones.isEmpty()) {
                    name = rec.phones.get(0).optString("number", "Unnamed");
                }
                if (name.isEmpty() && !rec.emails.isEmpty()) {
                    name = rec.emails.get(0).optString("address", "Unnamed");
                }
                if (name.isEmpty()) name = "Unnamed Contact";

                JSONObject obj = new JSONObject();
                obj.put("id", rec.id);
                obj.put("rawContactId", rec.rawContactId);
                obj.put("lookupKey", rec.lookupKey);
                obj.put("displayName", name);
                obj.put("firstName", rec.firstName);
                obj.put("lastName", rec.lastName);
                obj.put("company", rec.company);
                obj.put("note", rec.note);
                obj.put("starred", rec.starred);

                JSONArray pArr = new JSONArray();
                for (JSONObject p : rec.phones) pArr.put(p);
                obj.put("phones", pArr);
                obj.put("primaryPhone", rec.phones.isEmpty() ? "" : rec.phones.get(0).optString("number", ""));
                obj.put("primaryPhoneType", rec.phones.isEmpty() ? ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE : rec.phones.get(0).optInt("type", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE));

                JSONArray eArr = new JSONArray();
                for (JSONObject e : rec.emails) eArr.put(e);
                obj.put("emails", eArr);
                obj.put("primaryEmail", rec.emails.isEmpty() ? "" : rec.emails.get(0).optString("address", ""));

                contactsJson.put(obj);
            }

            result.put("total", contactsJson.length());
            result.put("starred", starredCount);
            result.put("withPhone", phoneCount);
            result.put("withEmail", emailCount);
            result.put("contacts", contactsJson);
        } catch (Exception error) {
            Log.e(TAG, "Failed loading contacts snapshot", error);
            try {
                result.put("error", error.getMessage());
                result.put("contacts", contactsJson);
            } catch (JSONException ignored) {}
        }
        return result;
    }

    static long saveContact(
            Context context,
            long contactId,
            String firstName,
            String lastName,
            String phone,
            int phoneType,
            String email,
            String company,
            String note,
            boolean starred) throws Exception {

        String first = safe(firstName).trim();
        String last = safe(lastName).trim();
        String tel = safe(phone).trim();
        String mail = safe(email).trim();
        String org = safe(company).trim();
        String memo = safe(note).trim();

        if (first.isEmpty() && last.isEmpty() && tel.isEmpty() && mail.isEmpty()) {
            throw new IllegalArgumentException("Enter at least a name, phone number, or email.");
        }

        ContentResolver resolver = context.getContentResolver();
        if (contactId <= 0) {
            ArrayList<ContentProviderOperation> ops = new ArrayList<>();
            ops.add(ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null)
                    .withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null)
                    .build());

            String fullName = (first + " " + last).trim();
            if (!fullName.isEmpty()) {
                ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, first)
                        .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, last)
                        .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, fullName)
                        .build());
            }
            if (!tel.isEmpty()) {
                ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, tel)
                        .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, phoneType > 0 ? phoneType : ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE)
                        .build());
            }
            if (!mail.isEmpty()) {
                ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, mail)
                        .withValue(ContactsContract.CommonDataKinds.Email.TYPE, ContactsContract.CommonDataKinds.Email.TYPE_HOME)
                        .build());
            }
            if (!org.isEmpty()) {
                ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.Organization.COMPANY, org)
                        .withValue(ContactsContract.CommonDataKinds.Organization.TYPE, ContactsContract.CommonDataKinds.Organization.TYPE_WORK)
                        .build());
            }
            if (!memo.isEmpty()) {
                ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, 0)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.Note.NOTE, memo)
                        .build());
            }

            ContentProviderResult[] res = resolver.applyBatch(ContactsContract.AUTHORITY, ops);
            long rawId = res.length > 0 && res[0].uri != null ? ContentUris.parseId(res[0].uri) : -1;
            long newContactId = findContactIdForRaw(resolver, rawId);
            if (newContactId > 0 && starred) {
                setStarred(context, newContactId, true);
            }
            return newContactId > 0 ? newContactId : rawId;
        }

        long rawId = findRawIdForContact(resolver, contactId);
        if (rawId <= 0) {
            throw new IllegalStateException("Contact record no longer exists.");
        }

        ArrayList<ContentProviderOperation> ops = new ArrayList<>();
        upsertSingleData(resolver, ops, rawId,
                ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE,
                first, last, (first + " " + last).trim(), 0);
        upsertPhone(resolver, ops, rawId, tel, phoneType > 0 ? phoneType : ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE);
        upsertSimpleValue(resolver, ops, rawId,
                ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE,
                ContactsContract.CommonDataKinds.Email.ADDRESS, mail,
                ContactsContract.CommonDataKinds.Email.TYPE, ContactsContract.CommonDataKinds.Email.TYPE_HOME);
        upsertSimpleValue(resolver, ops, rawId,
                ContactsContract.CommonDataKinds.Organization.CONTENT_ITEM_TYPE,
                ContactsContract.CommonDataKinds.Organization.COMPANY, org,
                ContactsContract.CommonDataKinds.Organization.TYPE, ContactsContract.CommonDataKinds.Organization.TYPE_WORK);
        upsertSimpleValue(resolver, ops, rawId,
                ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE,
                ContactsContract.CommonDataKinds.Note.NOTE, memo, null, 0);

        if (!ops.isEmpty()) {
            resolver.applyBatch(ContactsContract.AUTHORITY, ops);
        }
        setStarred(context, contactId, starred);
        return contactId;
    }

    static boolean setStarred(Context context, long contactId, boolean starred) {
        try {
            ContentValues values = new ContentValues();
            values.put(ContactsContract.Contacts.STARRED, starred ? 1 : 0);
            int updated = context.getContentResolver().update(
                    ContactsContract.Contacts.CONTENT_URI,
                    values,
                    ContactsContract.Contacts._ID + "=?",
                    new String[]{String.valueOf(contactId)});
            return updated > 0;
        } catch (Exception error) {
            Log.e(TAG, "Failed updating starred flag", error);
            return false;
        }
    }

    static boolean deleteContact(Context context, long contactId) {
        try {
            int deleted = context.getContentResolver().delete(
                    ContactsContract.RawContacts.CONTENT_URI,
                    ContactsContract.RawContacts.CONTACT_ID + "=?",
                    new String[]{String.valueOf(contactId)});
            return deleted > 0;
        } catch (Exception error) {
            Log.e(TAG, "Failed deleting contact", error);
            return false;
        }
    }

    static JSONObject findDuplicates(Context context) {
        JSONObject res = new JSONObject();
        JSONArray groups = new JSONArray();
        try {
            JSONObject snap = loadSnapshot(context, true, true);
            JSONArray all = snap.optJSONArray("contacts");
            if (all == null) all = new JSONArray();

            LinkedHashMap<String, List<JSONObject>> byPhone = new LinkedHashMap<>();
            LinkedHashMap<String, List<JSONObject>> byName = new LinkedHashMap<>();

            for (int i = 0; i < all.length(); i++) {
                JSONObject c = all.getJSONObject(i);
                String num = normalizePhoneKey(c.optString("primaryPhone", ""));
                if (!num.isEmpty()) {
                    List<JSONObject> list = byPhone.get(num);
                    if (list == null) {
                        list = new ArrayList<>();
                        byPhone.put(num, list);
                    }
                    list.add(c);
                }
                String name = c.optString("displayName", "").trim().toLowerCase(Locale.US);
                if (!name.isEmpty() && !"unnamed contact".equals(name)) {
                    List<JSONObject> list = byName.get(name);
                    if (list == null) {
                        list = new ArrayList<>();
                        byName.put(name, list);
                    }
                    list.add(c);
                }
            }

            for (Map.Entry<String, List<JSONObject>> entry : byPhone.entrySet()) {
                if (entry.getValue().size() > 1) {
                    JSONObject g = new JSONObject();
                    g.put("reason", "Same phone · " + entry.getValue().get(0).optString("primaryPhone", entry.getKey()));
                    JSONArray items = new JSONArray();
                    for (JSONObject item : entry.getValue()) items.put(item);
                    g.put("items", items);
                    groups.put(g);
                }
            }
            for (Map.Entry<String, List<JSONObject>> entry : byName.entrySet()) {
                if (entry.getValue().size() > 1) {
                    // Skip if all members already share the exact same primary phone group
                    String firstNum = normalizePhoneKey(entry.getValue().get(0).optString("primaryPhone", ""));
                    boolean allSamePhone = !firstNum.isEmpty();
                    for (JSONObject item : entry.getValue()) {
                        if (!firstNum.equals(normalizePhoneKey(item.optString("primaryPhone", "")))) {
                            allSamePhone = false;
                            break;
                        }
                    }
                    if (!allSamePhone) {
                        JSONObject g = new JSONObject();
                        g.put("reason", "Same name · " + entry.getValue().get(0).optString("displayName", ""));
                        JSONArray items = new JSONArray();
                        for (JSONObject item : entry.getValue()) items.put(item);
                        g.put("items", items);
                        groups.put(g);
                    }
                }
            }
            res.put("groups", groups);
            res.put("count", groups.length());
        } catch (Exception error) {
            Log.e(TAG, "Duplicate scan failed", error);
        }
        return res;
    }

    static String exportVcfAll(Context context) {
        JSONObject snap = loadSnapshot(context, true, true);
        JSONArray all = snap.optJSONArray("contacts");
        if (all == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < all.length(); i++) {
            JSONObject c = all.optJSONObject(i);
            if (c != null) appendVCard(sb, c);
        }
        return sb.toString();
    }

    static String exportSingleVcf(Context context, long contactId) {
        JSONObject snap = loadSnapshot(context, true, true);
        JSONArray all = snap.optJSONArray("contacts");
        if (all == null) return "";
        for (int i = 0; i < all.length(); i++) {
            JSONObject c = all.optJSONObject(i);
            if (c != null && c.optLong("id") == contactId) {
                StringBuilder sb = new StringBuilder();
                appendVCard(sb, c);
                return sb.toString();
            }
        }
        return "";
    }

    static int importVcf(Context context, String rawVcf) throws Exception {
        if (rawVcf == null || rawVcf.trim().isEmpty()) return 0;
        // Unfold RFC 2426/6350 folded lines
        String normalized = rawVcf.replace("\r\n ", "").replace("\r\n\t", "")
                .replace("\n ", "").replace("\n\t", "")
                .replace("\r\n", "\n").replace("\r", "\n");

        String[] lines = normalized.split("\n");
        boolean inCard = false;
        String fn = "";
        String first = "";
        String last = "";
        String tel = "";
        int telType = ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE;
        String email = "";
        String org = "";
        String note = "";
        int imported = 0;

        for (String line : lines) {
            String trimmed = line.trim();
            if ("BEGIN:VCARD".equalsIgnoreCase(trimmed)) {
                inCard = true;
                fn = "";
                first = "";
                last = "";
                tel = "";
                telType = ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE;
                email = "";
                org = "";
                note = "";
                continue;
            }
            if ("END:VCARD".equalsIgnoreCase(trimmed)) {
                if (inCard) {
                    if (first.isEmpty() && last.isEmpty() && !fn.isEmpty()) {
                        int sp = fn.lastIndexOf(' ');
                        if (sp > 0) {
                            first = fn.substring(0, sp).trim();
                            last = fn.substring(sp + 1).trim();
                        } else {
                            first = fn;
                        }
                    }
                    if (!first.isEmpty() || !last.isEmpty() || !tel.isEmpty() || !email.isEmpty()) {
                        saveContact(context, -1, first, last, tel, telType, email, org, note, false);
                        imported++;
                    }
                }
                inCard = false;
                continue;
            }
            if (!inCard) continue;

            int colon = trimmed.indexOf(':');
            if (colon <= 0) continue;
            String keyPart = trimmed.substring(0, colon).toUpperCase(Locale.US);
            String valPart = trimmed.substring(colon + 1);
            if (keyPart.contains("ENCODING=QUOTED-PRINTABLE")) {
                valPart = decodeQuotedPrintable(valPart);
            }
            valPart = unescapeVCard(valPart);

            String prop = keyPart.split(";")[0];
            if ("FN".equals(prop) && fn.isEmpty()) {
                fn = valPart.trim();
            } else if ("N".equals(prop)) {
                String[] parts = valPart.split(";", -1);
                if (parts.length > 0 && last.isEmpty()) last = parts[0].trim();
                if (parts.length > 1 && first.isEmpty()) first = parts[1].trim();
            } else if ("TEL".equals(prop) && tel.isEmpty()) {
                tel = valPart.trim();
                if (keyPart.contains("WORK")) telType = ContactsContract.CommonDataKinds.Phone.TYPE_WORK;
                else if (keyPart.contains("HOME")) telType = ContactsContract.CommonDataKinds.Phone.TYPE_HOME;
                else if (keyPart.contains("MAIN")) telType = ContactsContract.CommonDataKinds.Phone.TYPE_MAIN;
                else telType = ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE;
            } else if ("EMAIL".equals(prop) && email.isEmpty()) {
                email = valPart.trim();
            } else if ("ORG".equals(prop) && org.isEmpty()) {
                org = valPart.replace(";", " ").trim();
            } else if ("NOTE".equals(prop) && note.isEmpty()) {
                note = valPart.trim();
            }
        }
        return imported;
    }

    private static void appendVCard(StringBuilder sb, JSONObject c) {
        String display = c.optString("displayName", "");
        String first = c.optString("firstName", "");
        String last = c.optString("lastName", "");
        if (first.isEmpty() && last.isEmpty() && !display.isEmpty()) first = display;

        sb.append("BEGIN:VCARD\r\n");
        sb.append("VERSION:3.0\r\n");
        sb.append("N:").append(escapeVCard(last)).append(";").append(escapeVCard(first)).append(";;;\r\n");
        sb.append("FN:").append(escapeVCard(display)).append("\r\n");

        JSONArray phones = c.optJSONArray("phones");
        if (phones != null) {
            for (int i = 0; i < phones.length(); i++) {
                JSONObject p = phones.optJSONObject(i);
                if (p == null) continue;
                String num = p.optString("number", "");
                if (num.isEmpty()) continue;
                int t = p.optInt("type", ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE);
                String tStr = t == ContactsContract.CommonDataKinds.Phone.TYPE_HOME ? "HOME"
                        : (t == ContactsContract.CommonDataKinds.Phone.TYPE_WORK ? "WORK" : "CELL");
                sb.append("TEL;TYPE=").append(tStr).append(":").append(num).append("\r\n");
            }
        }
        JSONArray emails = c.optJSONArray("emails");
        if (emails != null) {
            for (int i = 0; i < emails.length(); i++) {
                JSONObject e = emails.optJSONObject(i);
                if (e == null) continue;
                String addr = e.optString("address", "");
                if (!addr.isEmpty()) {
                    sb.append("EMAIL;TYPE=INTERNET:").append(escapeVCard(addr)).append("\r\n");
                }
            }
        }
        String company = c.optString("company", "");
        if (!company.isEmpty()) {
            sb.append("ORG:").append(escapeVCard(company)).append("\r\n");
        }
        String note = c.optString("note", "");
        if (!note.isEmpty()) {
            sb.append("NOTE:").append(escapeVCard(note)).append("\r\n");
        }
        sb.append("END:VCARD\r\n");
    }

    private static void upsertSingleData(
            ContentResolver resolver,
            ArrayList<ContentProviderOperation> ops,
            long rawId,
            String mime,
            String first,
            String last,
            String fullName,
            int unused) {
        long rowId = findDataRowId(resolver, rawId, mime);
        if (rowId > 0) {
            ops.add(ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                    .withSelection(ContactsContract.Data._ID + "=?", new String[]{String.valueOf(rowId)})
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, first)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, last)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, fullName)
                    .build());
        } else if (!fullName.isEmpty()) {
            ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                    .withValue(ContactsContract.Data.MIMETYPE, mime)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, first)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, last)
                    .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, fullName)
                    .build());
        }
    }

    private static void upsertPhone(
            ContentResolver resolver,
            ArrayList<ContentProviderOperation> ops,
            long rawId,
            String tel,
            int phoneType) {
        long rowId = findDataRowId(resolver, rawId, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE);
        if (rowId > 0) {
            if (tel.isEmpty()) {
                ops.add(ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                        .withSelection(ContactsContract.Data._ID + "=?", new String[]{String.valueOf(rowId)})
                        .build());
            } else {
                ops.add(ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                        .withSelection(ContactsContract.Data._ID + "=?", new String[]{String.valueOf(rowId)})
                        .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, tel)
                        .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, phoneType)
                        .build());
            }
        } else if (!tel.isEmpty()) {
            ops.add(ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                    .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, tel)
                    .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, phoneType)
                    .build());
        }
    }

    private static void upsertSimpleValue(
            ContentResolver resolver,
            ArrayList<ContentProviderOperation> ops,
            long rawId,
            String mime,
            String col,
            String value,
            String typeCol,
            int typeVal) {
        long rowId = findDataRowId(resolver, rawId, mime);
        if (rowId > 0) {
            if (value.isEmpty()) {
                ops.add(ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI)
                        .withSelection(ContactsContract.Data._ID + "=?", new String[]{String.valueOf(rowId)})
                        .build());
            } else {
                ContentProviderOperation.Builder b = ContentProviderOperation.newUpdate(ContactsContract.Data.CONTENT_URI)
                        .withSelection(ContactsContract.Data._ID + "=?", new String[]{String.valueOf(rowId)})
                        .withValue(col, value);
                if (typeCol != null) b.withValue(typeCol, typeVal);
                ops.add(b.build());
            }
        } else if (!value.isEmpty()) {
            ContentProviderOperation.Builder b = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValue(ContactsContract.Data.RAW_CONTACT_ID, rawId)
                    .withValue(ContactsContract.Data.MIMETYPE, mime)
                    .withValue(col, value);
            if (typeCol != null) b.withValue(typeCol, typeVal);
            ops.add(b.build());
        }
    }

    private static long findDataRowId(ContentResolver resolver, long rawId, String mime) {
        try (Cursor c = resolver.query(
                ContactsContract.Data.CONTENT_URI,
                new String[]{ContactsContract.Data._ID},
                ContactsContract.Data.RAW_CONTACT_ID + "=? AND " + ContactsContract.Data.MIMETYPE + "=?",
                new String[]{String.valueOf(rawId), mime},
                ContactsContract.Data.IS_PRIMARY + " DESC, " + ContactsContract.Data._ID + " ASC LIMIT 1")) {
            if (c != null && c.moveToFirst()) return c.getLong(0);
        } catch (Exception ignored) {}
        return -1;
    }

    private static long findRawIdForContact(ContentResolver resolver, long contactId) {
        try (Cursor c = resolver.query(
                ContactsContract.RawContacts.CONTENT_URI,
                new String[]{ContactsContract.RawContacts._ID},
                ContactsContract.RawContacts.CONTACT_ID + "=? AND " + ContactsContract.RawContacts.DELETED + "=0",
                new String[]{String.valueOf(contactId)},
                ContactsContract.RawContacts._ID + " ASC LIMIT 1")) {
            if (c != null && c.moveToFirst()) return c.getLong(0);
        } catch (Exception ignored) {}
        return -1;
    }

    private static long findContactIdForRaw(ContentResolver resolver, long rawId) {
        if (rawId <= 0) return -1;
        try (Cursor c = resolver.query(
                ContactsContract.RawContacts.CONTENT_URI,
                new String[]{ContactsContract.RawContacts.CONTACT_ID},
                ContactsContract.RawContacts._ID + "=?",
                new String[]{String.valueOf(rawId)},
                null)) {
            if (c != null && c.moveToFirst()) return c.getLong(0);
        } catch (Exception ignored) {}
        return -1;
    }

    private static String normalizePhoneKey(String raw) {
        if (raw == null) return "";
        StringBuilder digits = new StringBuilder();
        for (int i = 0; i < raw.length(); i++) {
            char ch = raw.charAt(i);
            if (ch >= '0' && ch <= '9') digits.append(ch);
        }
        String d = digits.toString();
        return d.length() > 10 ? d.substring(d.length() - 10) : d;
    }

    private static String phoneTypeLabel(int type, String custom) {
        switch (type) {
            case ContactsContract.CommonDataKinds.Phone.TYPE_HOME: return "Home";
            case ContactsContract.CommonDataKinds.Phone.TYPE_WORK: return "Work";
            case ContactsContract.CommonDataKinds.Phone.TYPE_MAIN: return "Main";
            case ContactsContract.CommonDataKinds.Phone.TYPE_OTHER: return "Other";
            case ContactsContract.CommonDataKinds.Phone.TYPE_CUSTOM: return TextUtils.isEmpty(custom) ? "Custom" : custom;
            default: return "Mobile";
        }
    }

    private static String emailTypeLabel(int type, String custom) {
        switch (type) {
            case ContactsContract.CommonDataKinds.Email.TYPE_WORK: return "Work";
            case ContactsContract.CommonDataKinds.Email.TYPE_OTHER: return "Other";
            case ContactsContract.CommonDataKinds.Email.TYPE_CUSTOM: return TextUtils.isEmpty(custom) ? "Custom" : custom;
            default: return "Home";
        }
    }

    private static String escapeVCard(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\n", "\\n")
                .replace(";", "\\;")
                .replace(",", "\\,");
    }

    private static String unescapeVCard(String s) {
        if (s == null) return "";
        return s.replace("\\n", "\n")
                .replace("\\N", "\n")
                .replace("\\;", ";")
                .replace("\\,", ",")
                .replace("\\\\", "\\");
    }

    private static String decodeQuotedPrintable(String input) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (int i = 0; i < input.length(); i++) {
            char ch = input.charAt(i);
            if (ch == '=' && i + 2 < input.length()) {
                int hi = Character.digit(input.charAt(i + 1), 16);
                int lo = Character.digit(input.charAt(i + 2), 16);
                if (hi >= 0 && lo >= 0) {
                    out.write((hi << 4) | lo);
                    i += 2;
                    continue;
                }
            }
            out.write((byte) ch);
        }
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static int parseInt(String s, int fallback) {
        try {
            return TextUtils.isEmpty(s) ? fallback : Integer.parseInt(s);
        } catch (Exception ignored) {
            return fallback;
        }
    }
}
