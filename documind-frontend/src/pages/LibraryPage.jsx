import History from "./History";

import "../styles/library-premium.css";

export default function LibraryPage() {

  return (

    <div className="dm-library-page">

      <header className="dm-library-header">

        <h1 className="dm-library-title">
          Document Library
        </h1>

      </header>

      <History />

    </div>

  );
}