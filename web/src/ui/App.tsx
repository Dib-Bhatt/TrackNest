import { useEffect, useState } from 'react';
import { newProject, newTrack, projectEnd, type Project } from '../model';
import { deleteProject, listProjects, saveProject } from '../storage';
import { Studio } from './Studio';

interface InstallEvent extends Event { prompt(): Promise<void> }

export function App() {
  const [projects, setProjects] = useState<Project[] | null>(null);
  const [open, setOpen] = useState<Project | null>(null);
  const [install, setInstall] = useState<InstallEvent | null>(null);

  const refresh = () => listProjects().then((l) => setProjects(l.sort((a, b) => b.updatedAt - a.updatedAt)));
  useEffect(() => { refresh(); }, []);
  useEffect(() => {
    const h = (e: Event) => { e.preventDefault(); setInstall(e as InstallEvent); };
    window.addEventListener('beforeinstallprompt', h);
    return () => window.removeEventListener('beforeinstallprompt', h);
  }, []);

  if (open) return <Studio initial={open} onBack={() => { setOpen(null); refresh(); }} />;

  const create = async () => {
    const name = window.prompt('Project name', 'Untitled')?.trim();
    if (!name) return;
    const p = newProject(name.slice(0, 60));
    p.tracks.push({ ...newTrack('synth', 0), synthName: 'Init' });
    await saveProject(p);
    setOpen(p);
  };

  return (
    <div className="home">
      <header className="home-head">
        <img src={`${import.meta.env.BASE_URL}icon.svg`} alt="" width={52} height={52} />
        <div>
          <h1>TrackNest Web</h1>
          <p className="dim">Record, play synths, add FX and export a mix, all inside your browser.</p>
        </div>
        <div className="grow" />
        {install && <button className="btn ghost" onClick={() => install.prompt()}>Install app</button>}
        <button className="btn" onClick={create}>+ New project</button>
      </header>
      {projects === null ? <p className="dim pad">Loading…</p> : projects.length === 0 ? (
        <div className="empty">
          <p>No projects yet.</p>
          <button className="btn" onClick={create}>Create your first project</button>
          <p className="dim">Projects, recordings and presets are saved in this browser on this computer only.</p>
        </div>
      ) : (
        <ul className="project-list">
          {projects.map((p) => (
            <li key={p.id}>
              <button className="project" onClick={() => setOpen(p)}>
                <strong>{p.name}</strong>
                <span className="dim">{p.tracks.length} track{p.tracks.length === 1 ? '' : 's'} · {Math.round(projectEnd(p))} s · {new Date(p.updatedAt).toLocaleDateString()}</span>
              </button>
              <button className="mini" aria-label={`Delete ${p.name}`} onClick={async () => {
                if (confirm(`Delete “${p.name}” and all its recordings? This cannot be undone.`)) { await deleteProject(p); refresh(); }
              }}>✕</button>
            </li>
          ))}
        </ul>
      )}
      <footer className="dim foot">
        Also on Android: <a href="https://github.com/Dib-Bhatt/TrackNest/raw/main/TrackNest-1.0.apk">download the TrackNest APK</a>.
      </footer>
    </div>
  );
}
