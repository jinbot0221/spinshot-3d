import { useState } from 'react';
import type { FormEvent } from 'react';
import { createRoot } from 'react-dom/client';
import './style.css';

type Project = { id: string; name: string; barcode: string; managementNumber: string; owner: string; mode: string };
type Job = { id: string; version: number; status: string; progress: number; error?: string };
type Photo = { id: string; slot: number; complete: boolean; originalName: string };
type Defect = { id: string; photoId: string; x: number; y: number; note: string };

async function request<T>(url: string, init?: RequestInit): Promise<T> {
  const response = await fetch(url, init);
  if (!response.ok) throw new Error(`서버 요청 실패 (${response.status})`);
  return response.status === 204 ? undefined as T : response.json() as Promise<T>;
}

function App() {
  const [projects, setProjects] = useState<Project[] | null>(null);
  const [active, setActive] = useState<Project>();
  const [jobs, setJobs] = useState<Job[]>([]);
  const [photos, setPhotos] = useState<Photo[]>([]);
  const [defects, setDefects] = useState<Defect[]>([]);
  const [job, setJob] = useState<Job>();
  const [files, setFiles] = useState<string[]>([]);
  const [frame, setFrame] = useState('');
  const [original, setOriginal] = useState<Photo>();
  const [query, setQuery] = useState('');
  const [error, setError] = useState('');
  const [pending, setPending] = useState(false);
  const base = active ? `/api/projects/${active.id}` : '';
  const artifacts = job ? `${base}/jobs/${job.id}/files` : '';
  const marks = defects.filter(mark => mark.photoId === original?.id);

  async function run(task: () => Promise<void>) {
    setPending(true); setError('');
    try { await task(); }
    catch (error) { setError(error instanceof Error ? error.message : '서버 요청 실패'); }
    finally { setPending(false); }
  }
  function login(event: FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const form = new FormData(event.currentTarget);
    void run(async () => {
      const session = await request<{admin: boolean}>('/api/login', {
        method: 'POST',
        headers: {'Content-Type': 'application/json'},
        body: JSON.stringify(Object.fromEntries(form))
      });
      if (!session.admin) {
        await request('/api/logout', { method: 'POST' });
        throw new Error('관리자 계정으로 로그인하세요.');
      }
      setProjects(await request<Project[]>('/api/projects'));
    });
  }
  function inspect(project: Project) {
    void run(async () => {
      const path = `/api/projects/${project.id}`;
      const [nextJobs, nextPhotos, nextDefects] = await Promise.all([
        request<Job[]>(`${path}/jobs`), request<Photo[]>(`${path}/photos`), request<Defect[]>(`${path}/defects`)
      ]);
      setActive(project); setJobs(nextJobs); setPhotos(nextPhotos); setDefects(nextDefects);
      setJob(undefined); setFiles([]); setFrame(''); setOriginal(undefined);
    });
  }
  return <>
    <header><strong>라스토어</strong><span>상품 관리</span>
      {projects && <button disabled={pending} onClick={() => void run(async () => {
        await request('/api/logout', { method: 'POST' });
        setProjects(null); setActive(undefined);
      })}>로그아웃</button>}
    </header>
    <main>
      {error && <p role="alert" className="error">{error}</p>}
      {projects === null ? <form onSubmit={login}>
        <h1>관리자 로그인</h1>
        <label>계정<input name="username" autoComplete="username" required /></label>
        <label>비밀번호<input name="password" type="password" autoComplete="current-password" required /></label>
        <button disabled={pending} className="primary">로그인</button>
      </form> : <div className="workspace">
        <aside>
          <h1>상품 프로젝트</h1>
          <label>상품명 · 관리번호 · 바코드 검색<input value={query} onChange={e => setQuery(e.target.value)} /></label>
          <button disabled={pending} onClick={() => void run(async () => setProjects(await request<Project[]>('/api/projects')))}>목록 새로고침</button>
          {projects.filter(p => [p.name, p.managementNumber, p.barcode].some(value => value.toLowerCase().includes(query.toLowerCase())))
            .map(p => <button key={p.id} disabled={pending} className={active?.id === p.id ? 'project selected' : 'project'}
              onClick={() => inspect(p)}><b>{p.name}</b><small>{p.managementNumber}</small></button>)}
        </aside>
        {active && <section>
          <h2>{active.name}</h2>
          <p>{active.managementNumber} · {active.barcode || '바코드 미입력'} · {active.owner}</p>
          <button disabled={pending} onClick={() => inspect(active)}>작업 현황 새로고침</button>
          <details>
            <summary>상품 정보 수정</summary>
            <form key={active.id} className="edit" onSubmit={event => {
              event.preventDefault();
              const form = new FormData(event.currentTarget);
              void run(async () => {
                const updated = await request<Project>(base, {
                  method: 'PUT',
                  headers: {'Content-Type': 'application/json'},
                  body: JSON.stringify(Object.fromEntries(form)),
                });
                setActive(updated);
                setProjects(projects.map(project => project.id === updated.id ? updated : project));
              });
            }}>
              <label>상품명<input name="name" defaultValue={active.name} maxLength={200} required /></label>
              <label>바코드<input name="barcode" defaultValue={active.barcode} maxLength={128} /></label>
              <button disabled={pending}>상품 정보 저장</button>
            </form>
          </details>
          <h3>결과 버전</h3>
          <ul>{jobs.map(item => <li key={item.id}>
            v{item.version} · {item.status} · {item.progress}% {item.error}
            {item.status === 'done' && <button disabled={pending} onClick={() => void run(async () => {
              setFiles(await request<string[]>(`${base}/jobs/${item.id}/files`)); setJob(item); setFrame('');
            })}>파일 보기</button>}
          </li>)}</ul>
          {job && <div>
            <h3>버전 {job.version} 파일</h3>
            <a href={`${artifacts}/viewer.html`} target="_blank" rel="noreferrer">상품 뷰어 열기</a>
            <ul>{files.map(name => <li key={name}>
              <a href={`${artifacts}/${name}?download=true`}>{name} 다운로드</a>
              {name.endsWith('.jpg') && <button onClick={() => setFrame(name)}>비교 이미지 선택</button>}
            </li>)}</ul>
          </div>}
          <h3>원본 및 하자 확인</h3>
          <select aria-label="원본 이미지 선택" value={original?.id ?? ''} onChange={e => setOriginal(photos.find(p => p.id === e.target.value))}>
            <option value="">원본 이미지 선택</option>
            {photos.filter(p => p.complete).map(p => <option key={p.id} value={p.id}>{p.slot + 1}번 · {p.originalName}</option>)}
          </select>
          <div className="comparison">
            {original && <figure>
              <div className="marked">
                <img src={`${base}/photos/${original.id}/original?download=false`} alt="촬영 원본" />
                {marks.map((mark, index) => <span key={mark.id} className="mark"
                  style={{ left: `${mark.x * 100}%`, top: `${mark.y * 100}%` }} title={mark.note}>{index + 1}</span>)}
              </div>
              <figcaption>촬영 원본 · <a href={`${base}/photos/${original.id}/original`}>다운로드</a></figcaption>
              {marks.map((mark, index) => <p key={mark.id}>{index + 1}. {mark.note}</p>)}
            </figure>}
            {frame && <figure><img src={`${artifacts}/${frame}`} alt="보정 결과" /><figcaption>보정 결과 · {frame}</figcaption></figure>}
          </div>
        </section>}
      </div>}
    </main>
  </>;
}
createRoot(document.getElementById('root')!).render(<App />);
