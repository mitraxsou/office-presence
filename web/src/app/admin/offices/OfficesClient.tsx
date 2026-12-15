"use client";

import { useEffect, useMemo, useRef, useState } from "react";
import dynamic from "next/dynamic";
import { officesContainingPin } from "@/lib/office-containment";
import { isListedOffice } from "@/lib/office-list";
import { countsAs } from "@/lib/points-format";

const OfficeMap = dynamic(() => import("@/components/OfficeMap"), {
  ssr: false,
  loading: () => <span className="skeleton map" style={{ height: 560 }} />,
});

type Office = {
  id: string;
  name: string;
  latitude: number;
  longitude: number;
  radiusMeters: number;
  pointsPerVisitDay: number;
  addressLabel: string | null;
  status: "active" | "inactive" | "pending" | "rejected";
  deletedAt?: string | null;
  createdBy?: { email: string } | null;
};

type OfficeAction = "deactivate" | "delete" | "activate" | "points";

function pointsWord(n: number) {
  return n === 1 ? "1 point" : `${n} points`;
}

type PlaceHit = { name: string; address: string; lat: number; lng: number };

type Draft = {
  id: string;
  name: string;
  latitude: string;
  longitude: string;
  radiusMeters: string;
  pointsPerVisitDay: string;
  addressLabel: string | null;
};

const MAX_MERGE_RADIUS_METERS = 5000;

type MergeDraft = { pendingId: string; targetId: string; radius: string };

const emptyDraft = (): Draft => ({
  id: "",
  name: "",
  latitude: "",
  longitude: "",
  radiusMeters: "100",
  pointsPerVisitDay: "1",
  addressLabel: null,
});

export default function OfficesClient() {
  const [offices, setOffices] = useState<Office[] | null>(null);
  const [inByOffice, setInByOffice] = useState<Record<string, number>>({});
  const [selectedId, setSelectedId] = useState<string | null>(null);
  const [draft, setDraft] = useState<Draft>(emptyDraft());
  const [adding, setAdding] = useState(false);
  const [searchQ, setSearchQ] = useState("");
  const [places, setPlaces] = useState<PlaceHit[]>([]);
  const [searchBusy, setSearchBusy] = useState(false);
  const [msg, setMsg] = useState<{ kind: "ok" | "error"; text: string } | null>(null);
  const [busy, setBusy] = useState(false);
  const [confirm, setConfirm] = useState<{ id: string; action: OfficeAction } | null>(null);
  const [merge, setMerge] = useState<MergeDraft | null>(null);
  const searchTimer = useRef<ReturnType<typeof setTimeout> | null>(null);
  const msgRef = useRef<HTMLParagraphElement>(null);

  async function load() {
    const [offRes, statusRes] = await Promise.all([
      fetch("/api/admin/offices", { cache: "no-store" }),
      fetch("/api/admin/status", { cache: "no-store" }),
    ]);
    if (offRes.ok) {
      const j = await offRes.json();
      setOffices(j.offices);
    }
    if (statusRes.ok) {
      const j = await statusRes.json();
      const map: Record<string, number> = {};
      for (const u of j.users ?? []) {
        if (u.inOffice && u.officeLocationId) {
          map[u.officeLocationId] = (map[u.officeLocationId] ?? 0) + 1;
        }
      }
      setInByOffice(map);
    }
  }

  useEffect(() => {
    void load();
  }, []);

  useEffect(() => {
    if (msg) msgRef.current?.scrollIntoView({ block: "nearest" });
  }, [msg]);

  const listed = useMemo(
    () => (offices ?? []).filter((o) => isListedOffice(o)),
    [offices],
  );
  const pending = useMemo(() => (offices ?? []).filter((o) => o.status === "pending"), [offices]);
  const listedFences = useMemo(
    () =>
      listed.map((office) => ({
        id: office.id,
        name: office.name,
        lat: office.latitude,
        lng: office.longitude,
        radiusMeters: office.radiusMeters,
        status: office.status,
      })),
    [listed],
  );

  useEffect(() => {
    if (searchTimer.current) clearTimeout(searchTimer.current);
    const q = searchQ.trim();
    if (q.length < 2) {
      setPlaces([]);
      setSearchBusy(false);
      return;
    }
    setSearchBusy(true);
    searchTimer.current = setTimeout(async () => {
      const res = await fetch(`/api/geo/search?q=${encodeURIComponent(q)}`, { cache: "no-store" });
      const j = await res.json().catch(() => ({}));
      setPlaces(res.ok ? (j.places as PlaceHit[]) ?? [] : []);
      setSearchBusy(false);
    }, 400);
    return () => {
      if (searchTimer.current) clearTimeout(searchTimer.current);
    };
  }, [searchQ]);

  function selectOffice(o: Office) {
    setAdding(false);
    setConfirm(null);
    // Keep dirty draft when re-selecting the already expanded office (Enter in Name must not clobber).
    if (selectedId === o.id && !adding) {
      setSelectedId(o.id);
      return;
    }
    setSelectedId(o.id);
    setDraft({
      id: o.id,
      name: o.name,
      latitude: String(o.latitude),
      longitude: String(o.longitude),
      radiusMeters: String(o.radiusMeters),
      pointsPerVisitDay: String(o.pointsPerVisitDay),
      addressLabel: o.addressLabel,
    });
  }

  function startAdd() {
    setAdding(true);
    setConfirm(null);
    setSelectedId(null);
    setDraft(emptyDraft());
    setSearchQ("");
    setPlaces([]);
  }

  function setLatLng(lat: number, lng: number, label?: string | null, nameHint?: string) {
    setDraft((f) => ({
      ...f,
      latitude: lat.toFixed(6),
      longitude: lng.toFixed(6),
      name: f.name || (nameHint ?? ""),
      addressLabel: label ?? f.addressLabel,
    }));
    if (!label) {
      void fetch(`/api/geo/reverse?lat=${lat}&lng=${lng}`)
        .then((r) => r.json())
        .then((j) => {
          if (j.addressLabel) setDraft((f) => ({ ...f, addressLabel: j.addressLabel }));
        })
        .catch(() => undefined);
    }
  }

  async function save() {
    setBusy(true);
    setMsg(null);
    const payload = {
      ...(draft.id ? { id: draft.id } : {}),
      name: draft.name,
      latitude: Number(draft.latitude),
      longitude: Number(draft.longitude),
      radiusMeters: Number(draft.radiusMeters),
      pointsPerVisitDay: Number(draft.pointsPerVisitDay),
      addressLabel: draft.addressLabel,
    };
    const res = await fetch("/api/admin/offices", {
      method: draft.id ? "PATCH" : "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify(payload),
    });
    const j = await res.json().catch(() => ({}));
    setBusy(false);
    if (!res.ok) {
      setMsg({ kind: "error", text: j.error ?? "Save failed" });
      return;
    }
    setMsg({ kind: "ok", text: draft.id ? "Office saved" : "Office added" });
    setAdding(false);
    await load();
    if (j.office?.id) {
      const office = j.office as Office;
      setSelectedId(office.id);
      setDraft({
        id: office.id,
        name: office.name ?? draft.name,
        latitude: String(office.latitude ?? draft.latitude),
        longitude: String(office.longitude ?? draft.longitude),
        radiusMeters: String(office.radiusMeters ?? draft.radiusMeters),
        pointsPerVisitDay: String(office.pointsPerVisitDay ?? draft.pointsPerVisitDay),
        addressLabel: office.addressLabel ?? draft.addressLabel,
      });
    }
  }

  function confirmCopy(action: OfficeAction, name: string) {
    if (action === "deactivate") {
      return `Deactivate ${name}? It will stop matching new visits. Past days stay. You can activate it again.`;
    }
    if (action === "delete") {
      return `Delete ${name}? It will leave this list and stop matching new visits. Past days stay.`;
    }
    return `Activate ${name}? It will match new visits again.`;
  }

  async function runOfficeAction(o: Office, action: OfficeAction) {
    setBusy(true);
    setMsg(null);
    const res = action === "delete"
      ? await fetch(`/api/admin/offices?id=${encodeURIComponent(o.id)}`, {
          method: "DELETE",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ id: o.id }),
        })
      : await fetch("/api/admin/offices", {
          method: "PATCH",
          headers: { "Content-Type": "application/json" },
          body: JSON.stringify({ id: o.id, status: action === "deactivate" ? "inactive" : "active" }),
        });
    const j = await res.json().catch(() => ({}));
    setBusy(false);
    if (!res.ok) {
      setMsg({ kind: "error", text: typeof j.error === "string" ? j.error : "Request failed" });
      return;
    }
    setConfirm(null);
    if (action === "delete") {
      setMsg({ kind: "ok", text: `${o.name} deleted` });
      if (selectedId === o.id) {
        setSelectedId(null);
        setDraft(emptyDraft());
      }
      setOffices((prev) =>
        (prev ?? []).map((row) =>
          row.id === o.id ? { ...row, status: "inactive", deletedAt: new Date().toISOString() } : row,
        ),
      );
    } else if (action === "deactivate") {
      setMsg({ kind: "ok", text: `${o.name} deactivated` });
      setOffices((prev) =>
        (prev ?? []).map((row) => (row.id === o.id ? { ...row, status: "inactive", deletedAt: null } : row)),
      );
    } else {
      setMsg({ kind: "ok", text: `${o.name} activated` });
      setOffices((prev) =>
        (prev ?? []).map((row) => (row.id === o.id ? { ...row, status: "active", deletedAt: null } : row)),
      );
    }
    await load();
  }

  async function decidePending(o: Office, decision: "approve" | "reject") {
    let points: number | undefined;
    if (decision === "approve") {
      const v = window.prompt(`Counts as how many points for ${o.name}?`, String(o.pointsPerVisitDay));
      if (v == null) return;
      points = Number(v);
    }
    setMerge(null);
    const res = await fetch("/api/admin/offices/pending", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ id: o.id, decision, pointsPerVisitDay: points }),
    });
    setMsg(res.ok ? { kind: "ok", text: `${o.name} ${decision}d` } : { kind: "error", text: "Review failed" });
    await load();
  }

  async function mergeInto(pendingOffice: Office, targetName: string) {
    if (!merge || merge.pendingId !== pendingOffice.id) return;
    setBusy(true);
    setMsg(null);
    const res = await fetch("/api/admin/offices/pending", {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        id: pendingOffice.id,
        decision: "merge",
        targetOfficeId: merge.targetId,
        radiusMeters: Number(merge.radius),
      }),
    });
    const j = await res.json().catch(() => ({}));
    setBusy(false);
    if (!res.ok) {
      setMsg({ kind: "error", text: typeof j.error === "string" ? j.error : "Merge failed" });
      return;
    }
    setMerge(null);
    setMsg({ kind: "ok", text: `Merged into ${targetName}` });
    await load();
  }

  const lat = Number(draft.latitude);
  const lng = Number(draft.longitude);
  const hasPoint = draft.latitude !== "" && Number.isFinite(lat) && Number.isFinite(lng);
  const radius = Number(draft.radiusMeters) || 100;
  const editing = adding || Boolean(selectedId);

  const mapPins = useMemo(() => {
    const pins = listed.map((o) => ({
      id: o.id,
      lat: o.latitude,
      lng: o.longitude,
      radiusMeters: o.radiusMeters,
      label: o.name,
      selected: !adding && o.id === selectedId,
    }));
    if (adding && hasPoint) {
      pins.push({
        id: "__new",
        lat,
        lng,
        radiusMeters: radius,
        label: draft.name || "New office",
        selected: true,
      });
    } else if (selectedId && hasPoint) {
      return pins.map((p) =>
        p.id === selectedId
          ? { ...p, lat, lng, radiusMeters: radius, label: draft.name || p.label, selected: true }
          : { ...p, selected: false },
      );
    }
    return pins;
  }, [listed, selectedId, adding, hasPoint, lat, lng, radius, draft.name]);

  return (
    <div>
      <div className="op-whead">
        <div>
          <h1>Offices</h1>
          <p className="op-sub">
            {listed.length} office{listed.length === 1 ? "" : "s"}
            {pending.length ? `, ${pending.length} suggestion${pending.length === 1 ? "" : "s"} to review` : ""}
          </p>
        </div>
        <button type="button" className="btn btn-primary btn-sm" onClick={startAdd}>
          Add office
        </button>
      </div>

      {msg ? <p ref={msgRef} className={`status-msg ${msg.kind}`} role="status">{msg.text}</p> : null}

      {pending.length ? (
        <div className="card" style={{ marginBottom: 16 }}>
          <h2 style={{ marginTop: 0 }}>Suggestions to review</h2>
          {pending.map((o) => {
            const matches = officesContainingPin(
              { lat: o.latitude, lng: o.longitude },
              listedFences,
            );
            return (
              <div key={o.id} style={{ padding: "10px 0", borderTop: "1px solid var(--op-line)" }}>
                <div style={{ display: "flex", justifyContent: "space-between", gap: 12, flexWrap: "wrap" }}>
                  <div>
                    <strong>{o.name}</strong>
                    <div className="muted">{o.addressLabel ?? `${o.latitude.toFixed(5)}, ${o.longitude.toFixed(5)}`}</div>
                    <div className="muted">Suggested by {o.createdBy?.email ?? "someone"}</div>
                  </div>
                  <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
                    <button type="button" className="btn btn-primary btn-sm" disabled={busy} onClick={() => void decidePending(o, "approve")}>
                      Approve
                    </button>
                    <button type="button" className="btn btn-secondary btn-sm" disabled={busy} onClick={() => void decidePending(o, "reject")}>
                      Reject
                    </button>
                  </div>
                </div>
                {matches.map((match) => {
                  const open = merge?.pendingId === o.id && merge.targetId === match.id;
                  const radiusNum = open ? Number(merge.radius) : match.radiusMeters;
                  const radiusOk =
                    Number.isFinite(radiusNum) &&
                    radiusNum >= match.radiusMeters &&
                    radiusNum <= MAX_MERGE_RADIUS_METERS;
                  return (
                    <div key={match.id} style={{ marginTop: 8 }}>
                      <div className="muted">
                        Inside {match.name} ({Math.round(match.distanceMeters)} m from centre, radius {match.radiusMeters} m).
                      </div>
                      {open && merge ? (
                        <div style={{ display: "grid", gap: 8, marginTop: 8, maxWidth: 440 }}>
                          <div className="muted">The existing office keeps its name, centre, and points.</div>
                          {match.status === "inactive" ? <div className="muted">It stays deactivated.</div> : null}
                          <label className="field">
                            <span className="lab">Radius (m)</span>
                            <input
                              type="number"
                              min={match.radiusMeters}
                              max={MAX_MERGE_RADIUS_METERS}
                              step="any"
                              value={merge.radius}
                              onChange={(e) =>
                                setMerge({ pendingId: o.id, targetId: match.id, radius: e.target.value })
                              }
                            />
                          </label>
                          <div className="muted">
                            This pin is already inside. Raise the radius only if you want the fence larger.
                          </div>
                          <div style={{ display: "flex", gap: 8, flexWrap: "wrap" }}>
                            <button
                              type="button"
                              className="btn btn-secondary btn-sm"
                              disabled={busy}
                              onClick={() => setMerge(null)}
                            >
                              Cancel
                            </button>
                            <button
                              type="button"
                              className="btn btn-primary btn-sm"
                              disabled={busy || !radiusOk}
                              onClick={() => void mergeInto(o, match.name)}
                            >
                              Merge office
                            </button>
                          </div>
                        </div>
                      ) : (
                        <button
                          type="button"
                          className="btn btn-secondary btn-sm"
                          style={{ marginTop: 6 }}
                          disabled={busy}
                          onClick={() =>
                            setMerge({
                              pendingId: o.id,
                              targetId: match.id,
                              radius: String(match.radiusMeters),
                            })
                          }
                        >
                          Merge into {match.name}
                        </button>
                      )}
                    </div>
                  );
                })}
              </div>
            );
          })}
        </div>
      ) : null}

      <div className="op-offices-grid">
        <div style={{ display: "flex", flexDirection: "column", gap: 12 }}>
          {adding ? (
            <div className="op-ocard on" style={{ cursor: "default" }}>
              <b style={{ fontWeight: 700 }}>New office</b>
              <div style={{ display: "grid", gap: 10, marginTop: 12 }}>
                <label className="field">
                  <span className="lab">Name</span>
                  <input
                    value={draft.name}
                    onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                    placeholder="Office name"
                  />
                </label>
                <div style={{ display: "grid", gridTemplateColumns: "1fr 1fr", gap: 10 }}>
                  <label className="field">
                    <span className="lab">Radius (m)</span>
                    <input
                      type="number"
                      value={draft.radiusMeters}
                      onChange={(e) => setDraft({ ...draft, radiusMeters: e.target.value })}
                    />
                  </label>
                  <label className="field">
                    <span className="lab">Counts as (points)</span>
                    <input
                      type="number"
                      min={0}
                      value={draft.pointsPerVisitDay}
                      onChange={(e) => setDraft({ ...draft, pointsPerVisitDay: e.target.value })}
                    />
                  </label>
                </div>
                <div style={{ display: "flex", justifyContent: "flex-end", gap: 8 }}>
                  <button type="button" className="btn btn-secondary btn-sm" onClick={() => { setAdding(false); setDraft(emptyDraft()); }}>
                    Cancel
                  </button>
                  <button
                    type="button"
                    className="btn btn-primary btn-sm"
                    disabled={busy || !draft.name || !hasPoint}
                    onClick={() => void save()}
                  >
                    Save office
                  </button>
                </div>
              </div>
            </div>
          ) : null}

          {!offices ? (
            <div className="op-ocard">
              <span className="op-sk" style={{ width: "60%" }} />
            </div>
          ) : listed.length === 0 && !adding ? (
            <div className="op-empty" style={{ padding: 40 }}>
              <h2>No offices yet</h2>
              <p>Add an office so phones can match visits.</p>
            </div>
          ) : (
            listed.map((o) => {
              const on = !adding && selectedId === o.id;
              const inCount = inByOffice[o.id] ?? 0;
              return (
                <div
                  key={o.id}
                  className={`op-ocard${on ? " on" : ""}`}
                  role={on ? undefined : "button"}
                  tabIndex={on ? undefined : 0}
                  onClick={() => {
                    if (!on) selectOffice(o);
                  }}
                  onKeyDown={(e) => {
                    if (on) return;
                    if (e.key === "Enter" || e.key === " ") {
                      e.preventDefault();
                      selectOffice(o);
                    }
                  }}
                >
                  {!on ? (
                    <>
                      <div style={{ display: "flex", justifyContent: "space-between", gap: 10, alignItems: "center" }}>
                        <b style={{ fontWeight: 700 }}>{o.name}</b>
                        <span style={{ display: "flex", gap: 6, flexWrap: "wrap", justifyContent: "flex-end" }}>
                          {o.status === "inactive" ? <span className="op-badge out">Deactivated</span> : null}
                          <span className="op-badge out">{inCount} In</span>
                        </span>
                      </div>
                      <div className="op-meta-row" style={{ marginTop: 4 }}>
                        {o.addressLabel ?? `${o.latitude.toFixed(5)}, ${o.longitude.toFixed(5)}`}
                      </div>
                      <div className="meta">
                        <span>
                          Radius <b>{o.radiusMeters} m</b>
                        </span>
                        <span>
                          Counts as <b>{o.pointsPerVisitDay === 1 ? "1 point" : `${o.pointsPerVisitDay} points`}</b>
                        </span>
                      </div>
                    </>
                  ) : (
                    <>
                      <div
                        style={{ display: "flex", justifyContent: "space-between", gap: 10, alignItems: "flex-start" }}
                        onClick={(e) => e.stopPropagation()}
                      >
                        <label className="field" style={{ flex: 1, margin: 0 }}>
                          <span className="lab">Name</span>
                          <input
                            value={draft.name}
                            onChange={(e) => setDraft({ ...draft, name: e.target.value })}
                            placeholder="Office name"
                            aria-label="Office name"
                          />
                        </label>
                        <span style={{ display: "flex", gap: 6, flexWrap: "wrap", justifyContent: "flex-end", marginTop: 22 }}>
                          {o.status === "inactive" ? <span className="op-badge out">Deactivated</span> : null}
                          <span className="op-badge out">{inCount} In</span>
                        </span>
                      </div>
                      <div className="op-meta-row" style={{ marginTop: 4 }} onClick={(e) => e.stopPropagation()}>
                        {draft.addressLabel ??
                          o.addressLabel ??
                          `${Number(draft.latitude || o.latitude).toFixed(5)}, ${Number(draft.longitude || o.longitude).toFixed(5)}`}
                      </div>
                      <div
                        style={{ display: "flex", flexWrap: "wrap", gap: "4px 18px", marginTop: 8, fontSize: 13 }}
                        onClick={(e) => e.stopPropagation()}
                      >
                        <span>
                          <span className="muted">Latitude </span>
                          <code style={{ userSelect: "all" }}>{draft.latitude || String(o.latitude)}</code>
                        </span>
                        <span>
                          <span className="muted">Longitude </span>
                          <code style={{ userSelect: "all" }}>{draft.longitude || String(o.longitude)}</code>
                        </span>
                      </div>
                      <div
                        style={{
                          display: "grid",
                          gridTemplateColumns: "1fr 1fr",
                          gap: 10,
                          marginTop: 16,
                          paddingTop: 16,
                          borderTop: "1px solid var(--op-line)",
                        }}
                        onClick={(e) => e.stopPropagation()}
                      >
                        <label className="field">
                          <span className="lab">Radius (m)</span>
                          <input
                            type="number"
                            value={draft.radiusMeters}
                            onChange={(e) => setDraft({ ...draft, radiusMeters: e.target.value })}
                          />
                        </label>
                        <label className="field">
                          <span className="lab">Counts as (points)</span>
                          <input
                            type="number"
                            min={0}
                            value={draft.pointsPerVisitDay}
                            onChange={(e) => setDraft({ ...draft, pointsPerVisitDay: e.target.value })}
                          />
                          <span className="op-meta-row" style={{ marginTop: 4 }}>
                            Applies to visits from now on. Past days keep their points.
                          </span>
                        </label>
                      </div>
                      {confirm?.id === o.id && confirm.action === "points" ? (
                        <div
                          role="alertdialog"
                          aria-label="Change office points"
                          style={{ marginTop: 14 }}
                          onClick={(e) => e.stopPropagation()}
                        >
                          <b>
                            Change {o.name} from {o.pointsPerVisitDay} to {pointsWord(Number(draft.pointsPerVisitDay))}?
                          </b>
                          <p className="op-meta-row" style={{ marginTop: 4 }}>
                            Days already recorded keep {pointsWord(o.pointsPerVisitDay)}. New visits from now on count{" "}
                            {pointsWord(Number(draft.pointsPerVisitDay))}.
                          </p>
                        </div>
                      ) : confirm?.id === o.id ? (
                        <p className="op-meta-row" style={{ marginTop: 14 }} onClick={(e) => e.stopPropagation()}>
                          {confirmCopy(confirm.action, o.name)}
                        </p>
                      ) : null}
                      <div
                        style={{ display: "flex", justifyContent: "flex-end", gap: 8, marginTop: 14, flexWrap: "wrap" }}
                        onClick={(e) => e.stopPropagation()}
                      >
                        {confirm?.id === o.id && confirm.action === "points" ? (
                          <>
                            <button
                              type="button"
                              className="btn btn-secondary btn-sm"
                              disabled={busy}
                              onClick={() => {
                                setConfirm(null);
                                setDraft({ ...draft, pointsPerVisitDay: String(o.pointsPerVisitDay) });
                              }}
                            >
                              Cancel
                            </button>
                            <button
                              type="button"
                              className="btn btn-primary btn-sm"
                              disabled={busy}
                              onClick={() => {
                                setConfirm(null);
                                void save();
                              }}
                            >
                              Change points
                            </button>
                          </>
                        ) : confirm?.id === o.id ? (
                          <>
                            <button type="button" className="btn btn-secondary btn-sm" disabled={busy} onClick={() => setConfirm(null)}>
                              Cancel
                            </button>
                            <button
                              type="button"
                              className="btn btn-secondary btn-sm"
                              disabled={busy}
                              onClick={() => void runOfficeAction(o, confirm.action)}
                            >
                              {confirm.action === "deactivate"
                                ? "Deactivate office"
                                : confirm.action === "delete"
                                  ? "Delete office"
                                  : "Activate office"}
                            </button>
                          </>
                        ) : (
                          <>
                            {o.status === "inactive" ? (
                              <button
                                type="button"
                                className="btn btn-secondary btn-sm"
                                disabled={busy}
                                onClick={() => setConfirm({ id: o.id, action: "activate" })}
                              >
                                Activate office
                              </button>
                            ) : (
                              <button
                                type="button"
                                className="btn btn-secondary btn-sm"
                                disabled={busy}
                                onClick={() => setConfirm({ id: o.id, action: "deactivate" })}
                              >
                                Deactivate office
                              </button>
                            )}
                            <button
                              type="button"
                              className="btn btn-secondary btn-sm"
                              disabled={busy}
                              onClick={() => setConfirm({ id: o.id, action: "delete" })}
                            >
                              Delete office
                            </button>
                            <button
                              type="button"
                              className="btn btn-primary btn-sm"
                              disabled={busy || !draft.name.trim()}
                              onClick={() => {
                                if (Number(draft.pointsPerVisitDay) !== o.pointsPerVisitDay) {
                                  setConfirm({ id: o.id, action: "points" });
                                  return;
                                }
                                void save();
                              }}
                            >
                              Save office
                            </button>
                          </>
                        )}
                      </div>
                    </>
                  )}
                </div>
              );
            })
          )}
        </div>

        <div className="op-map-wrap">
          <div className="op-map-search">
            <label className="op-search" style={{ width: "100%", background: "var(--op-surface)" }}>
              <span aria-hidden>⌕</span>
              <input
                value={searchQ}
                onChange={(e) => setSearchQ(e.target.value)}
                placeholder="Search an address"
                aria-label="Search an address"
              />
            </label>
            {searchBusy ? <div className="op-meta-row" style={{ marginTop: 6 }}>Searching...</div> : null}
            {places.length ? (
              <div className="op-map-hits">
                {places.map((p, i) => (
                  <button
                    key={`${p.lat}-${p.lng}-${i}`}
                    type="button"
                    onClick={() => {
                      setLatLng(p.lat, p.lng, p.address, p.name);
                      setSearchQ("");
                      setPlaces([]);
                      if (!adding && !selectedId) startAdd();
                    }}
                  >
                    <strong>{p.name}</strong>
                    <span className="help">{p.address}</span>
                  </button>
                ))}
              </div>
            ) : null}
          </div>
          <OfficeMap
            height={560}
            center={hasPoint ? { lat, lng } : listed[0] ? { lat: listed[0].latitude, lng: listed[0].longitude } : null}
            pins={mapPins}
            onPick={(a, b) => {
              if (!editing) startAdd();
              setLatLng(a, b);
            }}
            onMove={(a, b) => {
              if (editing) setLatLng(a, b);
            }}
          />
          <div className="op-map-note">
            Drag the pin or set radius above. Changes apply when you save.
            {draft.addressLabel ? ` ${draft.addressLabel}` : ""}
            {hasPoint ? ` (${countsAs(Number(draft.pointsPerVisitDay) || 1)}, ${radius} m)` : ""}
          </div>
        </div>
      </div>
    </div>
  );
}
